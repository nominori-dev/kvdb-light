//! WAL record frames, byte-compatible with the Java `RecordCodec`.
//!
//! Frame: `op:u8 | key_len:u32 | key | value_len:u32 | value | crc32:u32`, big-endian.
//! The CRC covers every byte before it.

pub const OP_PUT: u8 = 0;
pub const OP_DELETE: u8 = 1;
pub const OP_BATCH: u8 = 2;
pub const MAX_FIELD_SIZE: usize = 64 * 1024 * 1024;
/// Smallest possible batch entry: a length prefix plus a frame with an empty key and value.
const MIN_BATCH_ENTRY: usize = 4 + 13;

#[derive(Debug, PartialEq, Eq)]
pub struct Record<'a> {
    pub op: u8,
    pub key: &'a [u8],
    pub value: &'a [u8],
}

pub fn encode_into(out: &mut Vec<u8>, op: u8, key: &[u8], value: &[u8]) {
    debug_assert!(key.len() <= MAX_FIELD_SIZE && value.len() <= MAX_FIELD_SIZE);
    let start = out.len();
    out.reserve(13 + key.len() + value.len());
    out.push(op);
    out.extend_from_slice(&(key.len() as u32).to_be_bytes());
    out.extend_from_slice(key);
    out.extend_from_slice(&(value.len() as u32).to_be_bytes());
    out.extend_from_slice(value);
    let crc = crc32fast::hash(&out[start..]);
    out.extend_from_slice(&crc.to_be_bytes());
}

fn take<'a>(input: &mut &'a [u8], len: usize) -> Option<&'a [u8]> {
    if len > input.len() {
        return None;
    }
    let (head, tail) = input.split_at(len);
    *input = tail;
    Some(head)
}

fn take_len(input: &mut &[u8]) -> Option<usize> {
    let len = u32::from_be_bytes(take(input, 4)?.try_into().ok()?) as usize;
    Some(len)
}

/// Decodes a buffer holding exactly one frame; `None` if it is malformed or corrupt.
pub fn decode(frame: &[u8]) -> Option<Record<'_>> {
    let mut rest = frame;
    let op = take(&mut rest, 1)?[0];
    if op > OP_BATCH {
        return None;
    }
    let key_len = take_len(&mut rest).filter(|len| *len <= MAX_FIELD_SIZE)?;
    let key = take(&mut rest, key_len)?;
    let value_len = take_len(&mut rest).filter(|len| *len <= MAX_FIELD_SIZE)?;
    let value = take(&mut rest, value_len)?;
    let stored = u32::from_be_bytes(rest.try_into().ok()?);
    (stored == crc32fast::hash(&frame[..frame.len() - 4])).then_some(Record { op, key, value })
}

/// Decodes a batch body completely before returning, so callers can apply all of it or none.
pub fn decode_batch(body: &[u8]) -> Option<Vec<Record<'_>>> {
    let mut rest = body;
    let count = take_len(&mut rest)?;
    if count > body.len() / MIN_BATCH_ENTRY {
        return None;
    }
    let mut records = Vec::with_capacity(count);
    for _ in 0..count {
        let size = take_len(&mut rest)?;
        let record = decode(take(&mut rest, size)?)?;
        if record.op == OP_BATCH {
            return None;
        }
        records.push(record);
    }
    rest.is_empty().then_some(records)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_java_frame_bytes() {
        let mut frame = Vec::new();
        encode_into(&mut frame, OP_PUT, b"key", b"value");
        assert_eq!(
            &frame[..17],
            &[0, 0, 0, 0, 3, b'k', b'e', b'y', 0, 0, 0, 5, b'v', b'a', b'l', b'u', b'e']
        );
        assert_eq!(
            decode(&frame),
            Some(Record {
                op: OP_PUT,
                key: b"key",
                value: b"value"
            })
        );
    }

    #[test]
    fn rejects_every_truncation_and_bit_flip() {
        let mut frame = Vec::new();
        encode_into(&mut frame, OP_PUT, b"key", b"value");
        for len in 0..frame.len() {
            assert_eq!(decode(&frame[..len]), None, "length {len}");
        }
        for bit in 0..frame.len() * 8 {
            let mut corrupt = frame.clone();
            corrupt[bit / 8] ^= 1 << (bit % 8);
            assert_eq!(decode(&corrupt), None, "bit {bit}");
        }
    }

    #[test]
    fn rejects_malformed_batches() {
        assert_eq!(decode_batch(&[]), None);
        assert_eq!(decode_batch(&u32::MAX.to_be_bytes()), None);
        assert_eq!(decode_batch(&[0, 0, 0, 0, 9]), None);
        assert_eq!(decode_batch(&[0, 0, 0, 0]), Some(vec![]));
    }
}
