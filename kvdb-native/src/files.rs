//! Snapshot and write-ahead log files, compatible with the Java `DbSnapshot` and `WalLog`.

use crate::codec::{self, Record, MAX_FIELD_SIZE, OP_BATCH};
use std::collections::HashMap;
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, BufWriter, ErrorKind, Read, Seek, SeekFrom, Write};
use std::os::unix::fs::FileExt;
use std::path::{Path, PathBuf};

pub type Map = HashMap<Box<[u8]>, Box<[u8]>>;

const MAGIC: &[u8; 4] = b"KVDB";
const SNAPSHOT_VERSION: u32 = 1;
const SNAPSHOT_HEADER: usize = 4 + 4 + 8 + 4;
const WAL_VERSION: u32 = 2;
const WAL_HEADER: usize = 4 + 4 + 8;
const BUFFER: usize = 256 * 1024;

pub fn corrupt(message: impl Into<String>) -> io::Error {
    io::Error::new(ErrorKind::InvalidData, message.into())
}

fn sibling(path: &Path, suffix: &str) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(suffix);
    name.into()
}

fn sync_parent(path: &Path) -> io::Result<()> {
    let parent = path.parent().filter(|p| !p.as_os_str().is_empty());
    File::open(parent.unwrap_or(Path::new(".")))?.sync_all()
}

/// Reads exactly `len` bytes onto the end of `out`.
fn read_onto(input: &mut impl Read, out: &mut Vec<u8>, len: usize) -> io::Result<()> {
    let start = out.len();
    out.resize(start + len, 0);
    input.read_exact(&mut out[start..])
}

pub fn write_snapshot(path: &Path, map: &Map) -> io::Result<()> {
    let mut entries: Vec<_> = map.iter().collect();
    entries.sort_unstable_by_key(|(key, _)| *key);

    let tmp = sibling(path, ".tmp");
    let mut out = BufWriter::with_capacity(BUFFER, File::create(&tmp)?);
    let mut crc = crc32fast::Hasher::new();
    out.write_all(&[0; SNAPSHOT_HEADER])?;
    for (key, value) in entries {
        for field in [key, value] {
            let len = (field.len() as u32).to_be_bytes();
            crc.update(&len);
            crc.update(field);
            out.write_all(&len)?;
            out.write_all(field)?;
        }
    }
    out.flush()?;
    // The checksum is only known now. The file is not visible until the rename below.
    let mut header = Vec::with_capacity(SNAPSHOT_HEADER);
    header.extend_from_slice(MAGIC);
    header.extend_from_slice(&SNAPSHOT_VERSION.to_be_bytes());
    header.extend_from_slice(&(map.len() as u64).to_be_bytes());
    header.extend_from_slice(&crc.finalize().to_be_bytes());
    out.get_ref().write_all_at(&header, 0)?;
    out.get_ref().sync_all()?;
    drop(out);
    fs::rename(&tmp, path)?;
    sync_parent(path)
}

pub fn read_snapshot(path: &Path) -> io::Result<Map> {
    let file = match File::open(path) {
        Ok(file) => file,
        Err(e) if e.kind() == ErrorKind::NotFound => return Ok(Map::new()),
        Err(e) => return Err(e),
    };
    let mut remaining = file.metadata()?.len();
    let mut input = BufReader::with_capacity(BUFFER, file);
    let mut header = [0; SNAPSHOT_HEADER];
    input.read_exact(&mut header)?;
    remaining -= SNAPSHOT_HEADER as u64;
    if &header[..4] != MAGIC {
        return Err(corrupt("Snapshot file is corrupt: bad magic"));
    }
    let version = u32::from_be_bytes(header[4..8].try_into().unwrap());
    if version != SNAPSHOT_VERSION {
        return Err(corrupt(format!(
            "Snapshot file is corrupt: unsupported version {version}"
        )));
    }
    let count = u64::from_be_bytes(header[8..16].try_into().unwrap());
    let stored = u32::from_be_bytes(header[16..20].try_into().unwrap());
    if count > remaining / 8 {
        return Err(corrupt("Invalid snapshot count"));
    }

    let mut crc = crc32fast::Hasher::new();
    let mut field = || -> io::Result<Box<[u8]>> {
        let mut len = [0; 4];
        input.read_exact(&mut len)?;
        crc.update(&len);
        remaining = remaining.saturating_sub(4);
        let len = u32::from_be_bytes(len) as usize;
        if len > MAX_FIELD_SIZE || len as u64 > remaining {
            return Err(corrupt("Invalid snapshot field length"));
        }
        let mut data = vec![0; len].into_boxed_slice();
        input.read_exact(&mut data)?;
        crc.update(&data);
        remaining -= len as u64;
        Ok(data)
    };
    let mut map = Map::with_capacity(count as usize);
    for _ in 0..count {
        let key = field()?;
        let value = field()?;
        map.insert(key, value);
    }
    if crc.finalize() != stored {
        return Err(corrupt("Snapshot file is corrupt: checksum mismatch"));
    }
    Ok(map)
}

pub struct Wal {
    path: PathBuf,
    file: File,
    sync_writes: bool,
    generation: u64,
    end: u64,
    frames: u64,
    grouping: bool,
    /// End of the synced part while later frames wait for `end_group`.
    synced_end: Option<u64>,
    sync_failed: bool,
}

fn wal_header(generation: u64) -> [u8; WAL_HEADER] {
    let mut header = [0; WAL_HEADER];
    header[..4].copy_from_slice(MAGIC);
    header[4..8].copy_from_slice(&WAL_VERSION.to_be_bytes());
    header[8..].copy_from_slice(&generation.to_be_bytes());
    header
}

fn open_rw(path: &Path) -> io::Result<File> {
    OpenOptions::new().read(true).write(true).open(path)
}

impl Wal {
    pub fn open(path: &Path, sync_writes: bool) -> io::Result<Wal> {
        let (file, generation) = match open_rw(path) {
            Ok(file) => Self::open_existing(path, file)?,
            Err(e) if e.kind() == ErrorKind::NotFound => {
                let file = OpenOptions::new()
                    .read(true)
                    .write(true)
                    .create_new(true)
                    .open(path)?;
                file.write_all_at(&wal_header(1), 0)?;
                file.sync_all()?;
                sync_parent(path)?;
                (file, 1)
            }
            Err(e) => return Err(e),
        };
        Ok(Wal {
            path: path.to_owned(),
            end: file.metadata()?.len(),
            file,
            sync_writes,
            generation,
            frames: 0,
            grouping: false,
            synced_end: None,
            sync_failed: false,
        })
    }

    fn open_existing(path: &Path, file: File) -> io::Result<(File, u64)> {
        if file.metadata()?.len() < WAL_HEADER as u64 {
            return Err(corrupt("WAL file is corrupt: header too short"));
        }
        let mut header = [0; WAL_HEADER];
        file.read_exact_at(&mut header, 0)?;
        if &header[..4] != MAGIC {
            return Err(corrupt("WAL file is corrupt: bad magic"));
        }
        let generation = u64::from_be_bytes(header[8..].try_into().unwrap());
        match u32::from_be_bytes(header[4..8].try_into().unwrap()) {
            WAL_VERSION => Ok((file, generation)),
            1 => {
                let upgrade = sibling(path, ".upgrade");
                fs::copy(path, &upgrade)?;
                let replacement = open_rw(&upgrade)?;
                replacement.write_all_at(&wal_header(generation), 0)?;
                replacement.sync_all()?;
                fs::rename(&upgrade, path)?;
                sync_parent(path)?;
                Ok((replacement, generation))
            }
            version => Err(corrupt(format!(
                "WAL file is corrupt: unsupported version {version}"
            ))),
        }
    }

    /// Applies every intact frame in order, then cuts off whatever follows the last one.
    pub fn replay(&mut self, mut apply: impl FnMut(Record<'_>)) -> io::Result<()> {
        let length = self.file.metadata()?.len();
        let mut valid_end = WAL_HEADER as u64;
        self.frames = 0;
        self.file.seek(SeekFrom::Start(valid_end))?;
        let mut input = BufReader::with_capacity(BUFFER, &self.file);
        let mut frame = Vec::new();
        while read_frame(&mut input, &mut frame, length - valid_end)? {
            let Some(record) = codec::decode(&frame) else {
                break;
            };
            if record.op == OP_BATCH {
                let Some(batch) = codec::decode_batch(record.value) else {
                    break;
                };
                batch.into_iter().for_each(&mut apply);
            } else {
                apply(record);
            }
            valid_end += frame.len() as u64;
            self.frames += 1;
        }
        self.file.set_len(valid_end)?;
        self.end = valid_end;
        Ok(())
    }

    /// Appends encoded bytes as one frame. After an error the caller must stop using the log.
    pub fn append(&mut self, frame: &[u8]) -> io::Result<()> {
        let sync_now = self.sync_writes && !self.grouping;
        let written = self.file.write_all_at(frame, self.end).and_then(|()| {
            if sync_now {
                self.sync()
            } else {
                Ok(())
            }
        });
        if let Err(e) = written {
            // Best effort: recovery also drops a torn frame, but not a complete unsynced one.
            let _ = self.file.set_len(self.end).and_then(|()| self.sync());
            return Err(e);
        }
        if self.sync_writes && self.grouping {
            self.synced_end.get_or_insert(self.end);
        }
        self.end += frame.len() as u64;
        self.frames += 1;
        Ok(())
    }

    /// Atomically replaces the log with an empty one of the next generation.
    pub fn reset(&mut self) -> io::Result<()> {
        let generation = self.generation.wrapping_add(1);
        let tmp = sibling(&self.path, ".reset");
        let replacement = OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(true)
            .open(&tmp)?;
        replacement.write_all_at(&wal_header(generation), 0)?;
        replacement.sync_all()?;
        fs::rename(&tmp, &self.path)?;
        sync_parent(&self.path)?;
        self.file = replacement;
        self.generation = generation;
        self.end = WAL_HEADER as u64;
        self.frames = 0;
        self.synced_end = None;
        Ok(())
    }

    pub fn sync(&mut self) -> io::Result<()> {
        if self.sync_failed {
            // The OS may have dropped the unwritten data, so a retry could succeed without saving it.
            return Err(io::Error::other("An earlier WAL sync failed"));
        }
        let result = self.file.sync_all();
        self.sync_failed = result.is_err();
        if result.is_ok() {
            self.synced_end = None;
        }
        result
    }

    /// Lets appends skip their own sync until `end_group`.
    pub fn begin_group(&mut self) {
        self.grouping = true;
    }

    /// Syncs the frames appended since `begin_group`, or tries to remove them if that fails.
    pub fn end_group(&mut self) -> io::Result<()> {
        self.grouping = false;
        let Some(end) = self.synced_end else {
            return Ok(());
        };
        self.sync().inspect_err(|_| {
            let _ = self.file.set_len(end);
        })
    }

    pub fn frames(&self) -> u64 {
        self.frames
    }

    #[cfg(test)]
    pub fn break_syncs(&mut self) {
        self.sync_failed = true;
    }

    #[cfg(test)]
    pub fn break_writes(&mut self) {
        self.file = File::open(&self.path).unwrap();
    }
}

/// Reads one frame of at most `available` bytes; `false` at the end or at an impossible length.
/// Lengths are checked before allocating, so garbage cannot request huge buffers.
fn read_frame(input: &mut impl Read, frame: &mut Vec<u8>, available: u64) -> io::Result<bool> {
    frame.clear();
    let mut needed = 13;
    if available < needed {
        return Ok(false);
    }
    read_onto(input, frame, 1)?;
    for _ in 0..2 {
        read_onto(input, frame, 4)?;
        let len = u32::from_be_bytes(frame[frame.len() - 4..].try_into().unwrap()) as usize;
        needed += len as u64;
        if len > MAX_FIELD_SIZE || needed > available {
            return Ok(false);
        }
        read_onto(input, frame, len)?;
    }
    read_onto(input, frame, 4)?;
    Ok(true)
}
