//! The in-memory map with its log, snapshot and single active transaction.
//!
//! Locking, transaction ownership and refusing work after an I/O error are the Java caller's job.

use crate::codec::{self, Record, MAX_FIELD_SIZE, OP_BATCH, OP_DELETE, OP_PUT};
use crate::files::{self, Map, Wal};
use std::io;
use std::path::{Path, PathBuf};

const KEEP_BUFFER: usize = 1024 * 1024;

#[derive(Debug)]
pub enum Error {
    /// The request was refused and the store is still usable.
    Rejected(&'static str),
    /// Disk state is uncertain; the store must be reopened.
    Io(io::Error),
}

impl From<io::Error> for Error {
    fn from(e: io::Error) -> Self {
        Error::Io(e)
    }
}

/// A changed key and the value it had before, if any.
type Change = (Box<[u8]>, Option<Box<[u8]>>);

struct Transaction {
    /// Oldest change first.
    undo: Vec<Change>,
    /// Batch body: a record count followed by length-prefixed frames.
    batch: Vec<u8>,
    count: u32,
}

pub struct Store {
    map: Map,
    wal: Wal,
    snapshot: PathBuf,
    checkpoint_after: u64,
    transaction: Option<Transaction>,
    frame: Vec<u8>,
}

fn apply(map: &mut Map, record: &Record<'_>) -> Option<Box<[u8]>> {
    if record.op == OP_DELETE {
        map.remove(record.key)
    } else if let Some(value) = map.get_mut(record.key) {
        Some(std::mem::replace(value, record.value.into()))
    } else {
        map.insert(record.key.into(), record.value.into())
    }
}

impl Store {
    pub fn open(
        snapshot: &Path,
        wal: &Path,
        sync: bool,
        checkpoint_after: u64,
    ) -> io::Result<Self> {
        let mut map = files::read_snapshot(snapshot)?;
        let mut wal = Wal::open(wal, sync)?;
        wal.replay(|record| {
            apply(&mut map, &record);
        })?;
        Ok(Store {
            map,
            wal,
            snapshot: snapshot.to_owned(),
            checkpoint_after,
            transaction: None,
            frame: Vec::new(),
        })
    }

    pub fn get(&self, key: &[u8]) -> Option<&[u8]> {
        self.map.get(key).map(|value| &**value)
    }

    pub fn contains(&self, key: &[u8]) -> bool {
        self.map.contains_key(key)
    }

    pub fn put(&mut self, key: &[u8], value: &[u8]) -> Result<(), Error> {
        self.mutate(Record {
            op: OP_PUT,
            key,
            value,
        })
    }

    /// Replaces an existing value; `false` if the key is absent.
    pub fn update(&mut self, key: &[u8], value: &[u8]) -> Result<bool, Error> {
        if !self.contains(key) {
            return Ok(false);
        }
        self.put(key, value).map(|()| true)
    }

    pub fn delete(&mut self, key: &[u8]) -> Result<bool, Error> {
        if !self.contains(key) {
            return Ok(false);
        }
        self.mutate(Record {
            op: OP_DELETE,
            key,
            value: &[],
        })
        .map(|()| true)
    }

    fn mutate(&mut self, record: Record<'_>) -> Result<(), Error> {
        if record.key.len() > MAX_FIELD_SIZE || record.value.len() > MAX_FIELD_SIZE {
            return Err(Error::Rejected("Record exceeds 64 MiB field limit"));
        }
        if let Some(tx) = &mut self.transaction {
            let start = tx.batch.len();
            tx.batch.extend_from_slice(&[0; 4]);
            codec::encode_into(&mut tx.batch, record.op, record.key, record.value);
            let size = (tx.batch.len() - start - 4) as u32;
            tx.batch[start..start + 4].copy_from_slice(&size.to_be_bytes());
            tx.count += 1;
            let previous = apply(&mut self.map, &record);
            tx.undo.push((record.key.into(), previous));
            return Ok(());
        }
        self.checkpoint_if_due()?;
        self.append(record.op, record.key, record.value)?;
        apply(&mut self.map, &record);
        Ok(())
    }

    fn append(&mut self, op: u8, key: &[u8], value: &[u8]) -> io::Result<()> {
        self.frame.clear();
        self.frame.shrink_to(KEEP_BUFFER);
        codec::encode_into(&mut self.frame, op, key, value);
        self.wal.append(&self.frame)
    }

    fn checkpoint_if_due(&mut self) -> Result<(), Error> {
        if self.wal.frames() >= self.checkpoint_after {
            self.checkpoint()?;
        }
        Ok(())
    }

    pub fn checkpoint(&mut self) -> Result<(), Error> {
        if self.transaction.is_some() {
            return Err(Error::Rejected("Cannot checkpoint an active transaction"));
        }
        self.wal.sync()?;
        files::write_snapshot(&self.snapshot, &self.map)?;
        self.wal.reset()?;
        Ok(())
    }

    pub fn begin_group(&mut self) -> Result<(), Error> {
        self.wal.begin_group();
        Ok(())
    }

    /// On an error, none of the group's writes may be reported as successful.
    pub fn end_group(&mut self) -> Result<(), Error> {
        Ok(self.wal.end_group()?)
    }

    pub fn begin(&mut self) -> Result<(), Error> {
        if self.transaction.is_some() {
            return Err(Error::Rejected("Nested transactions are not supported"));
        }
        self.checkpoint_if_due()?;
        self.transaction = Some(Transaction {
            undo: Vec::new(),
            batch: vec![0; 4],
            count: 0,
        });
        Ok(())
    }

    /// Logs the transaction as one frame. Any failure undoes it; it is over either way.
    pub fn commit(&mut self) -> Result<(), Error> {
        let Some(mut tx) = self.transaction.take() else {
            return Err(Error::Rejected("No active transaction"));
        };
        if tx.count == 0 {
            return Ok(());
        }
        tx.batch[..4].copy_from_slice(&tx.count.to_be_bytes());
        let result = if tx.batch.len() > MAX_FIELD_SIZE {
            Err(Error::Rejected("Transaction exceeds 64 MiB"))
        } else {
            self.append(OP_BATCH, &[], &tx.batch).map_err(Error::Io)
        };
        if result.is_err() {
            self.undo(tx);
        }
        result
    }

    pub fn rollback(&mut self) {
        if let Some(tx) = self.transaction.take() {
            self.undo(tx);
        }
    }

    fn undo(&mut self, tx: Transaction) {
        for (key, previous) in tx.undo.into_iter().rev() {
            match previous {
                Some(value) => self.map.insert(key, value),
                None => self.map.remove(&key),
            };
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    fn open(dir: &TempDir) -> Store {
        let (db, wal) = (dir.path().join("t.db"), dir.path().join("t.db-wal"));
        Store::open(&db, &wal, true, 1000).unwrap()
    }

    #[test]
    fn rollback_restores_repeated_changes_to_one_key() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.put(b"a", b"1").unwrap();
        store.begin().unwrap();
        store.put(b"a", b"2").unwrap();
        store.delete(b"a").unwrap();
        store.put(b"a", b"3").unwrap();
        store.put(b"b", b"4").unwrap();
        store.rollback();
        assert_eq!(store.get(b"a"), Some(&b"1"[..]));
        assert!(!store.contains(b"b"));
    }

    #[test]
    fn failed_write_changes_neither_memory_nor_disk() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.put(b"a", b"1").unwrap();
        store.wal.break_writes();
        assert!(matches!(store.put(b"a", b"2"), Err(Error::Io(_))));
        assert_eq!(store.get(b"a"), Some(&b"1"[..]));
        drop(store);
        assert_eq!(open(&dir).get(b"a"), Some(&b"1"[..]));
    }

    #[test]
    fn failed_commit_undoes_the_transaction() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.put(b"a", b"1").unwrap();
        store.begin().unwrap();
        store.put(b"a", b"2").unwrap();
        store.put(b"b", b"3").unwrap();
        store.wal.break_writes();
        assert!(matches!(store.commit(), Err(Error::Io(_))));
        assert_eq!(store.get(b"a"), Some(&b"1"[..]));
        assert!(!store.contains(b"b"));
        drop(store);
        let store = open(&dir);
        assert_eq!(store.get(b"a"), Some(&b"1"[..]));
        assert!(!store.contains(b"b"));
    }

    #[test]
    fn group_survives_reopen_and_failed_group_does_not() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.begin_group().unwrap();
        store.put(b"a", b"1").unwrap();
        store.put(b"b", b"2").unwrap();
        store.end_group().unwrap();
        store.begin_group().unwrap();
        store.put(b"a", b"3").unwrap();
        store.delete(b"b").unwrap();
        store.wal.break_syncs();
        assert!(matches!(store.end_group(), Err(Error::Io(_))));
        drop(store);
        let store = open(&dir);
        assert_eq!(store.get(b"a"), Some(&b"1"[..]));
        assert_eq!(store.get(b"b"), Some(&b"2"[..]));
    }

    #[test]
    fn oversized_commit_is_undone_and_store_stays_usable() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.begin().unwrap();
        store.put(b"a", &vec![0; MAX_FIELD_SIZE]).unwrap();
        assert!(matches!(store.commit(), Err(Error::Rejected(_))));
        assert!(!store.contains(b"a"));
        store.put(b"a", b"1").unwrap();
        drop(store);
        assert_eq!(open(&dir).get(b"a"), Some(&b"1"[..]));
    }

    #[test]
    fn corrupt_snapshot_is_refused() {
        let dir = TempDir::new().unwrap();
        let mut store = open(&dir);
        store.put(b"key", b"value").unwrap();
        store.checkpoint().unwrap();
        drop(store);
        let path = dir.path().join("t.db");
        let good = std::fs::read(&path).unwrap();
        for index in 0..good.len() {
            let mut bad = good.clone();
            bad[index] ^= 0x01;
            std::fs::write(&path, &bad).unwrap();
            assert!(files::read_snapshot(&path).is_err(), "byte {index}");
            std::fs::write(&path, &good[..index]).unwrap();
            assert!(files::read_snapshot(&path).is_err(), "length {index}");
        }
    }
}
