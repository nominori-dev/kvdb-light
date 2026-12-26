//! JNI entry points for `com.nominori.persistence.io.NativeStore`.
//!
//! Safety contract, upheld by `NativeWalKeyValueMap`: a handle comes from `open`, is used by one
//! thread at a time, and is never used after `close`.

#[cfg(not(unix))]
compile_error!("kvdb-native supports Unix only; other platforms use the Java store");

mod codec;
mod files;
mod store;

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use store::{Error, Store};

enum Failure {
    Store(Error),
    Jni(jni::errors::Error),
}

impl<E: Into<Error>> From<E> for Failure {
    fn from(e: E) -> Self {
        Failure::Store(e.into())
    }
}

impl From<jni::errors::Error> for Failure {
    fn from(e: jni::errors::Error) -> Self {
        Failure::Jni(e)
    }
}

/// Runs `body`, turning errors and panics into a pending Java exception.
/// `IOException` tells the Java side to stop using the store; `DatabaseException` does not.
fn guard<'l, T>(
    env: &mut JNIEnv<'l>,
    fallback: T,
    body: impl FnOnce(&mut JNIEnv<'l>) -> Result<T, Failure>,
) -> T {
    let (class, message) = match catch_unwind(AssertUnwindSafe(|| body(env))) {
        Ok(Ok(value)) => return value,
        Ok(Err(Failure::Store(Error::Rejected(message)))) => (
            "com/nominori/exception/DatabaseException",
            message.to_owned(),
        ),
        Ok(Err(Failure::Store(Error::Io(e)))) => ("java/io/IOException", e.to_string()),
        Ok(Err(Failure::Jni(e))) => ("java/io/IOException", format!("JNI call failed: {e}")),
        Err(_) => ("java/io/IOException", "Native store panicked".to_owned()),
    };
    // Keep an exception the JVM already raised, such as OutOfMemoryError.
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, message);
    }
    fallback
}

/// # Safety
/// See the module contract.
unsafe fn store<'a>(handle: jlong) -> &'a mut Store {
    &mut *(handle as *mut Store)
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_open<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    snapshot: JString<'l>,
    wal: JString<'l>,
    sync: jboolean,
    checkpoint_after: jint,
) -> jlong {
    guard(&mut env, 0, |env| {
        let snapshot = PathBuf::from(String::from(env.get_string(&snapshot)?));
        let wal = PathBuf::from(String::from(env.get_string(&wal)?));
        let store = Store::open(&snapshot, &wal, sync != 0, checkpoint_after.max(1) as u64)?;
        Ok(Box::into_raw(Box::new(store)) as jlong)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_close<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
) {
    guard(&mut env, (), |_| {
        drop(unsafe { Box::from_raw(handle as *mut Store) });
        Ok(())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_get<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    key: JByteArray<'l>,
) -> jbyteArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let key = env.convert_byte_array(&key)?;
        match unsafe { store(handle) }.get(&key) {
            Some(value) => Ok(env.byte_array_from_slice(value)?.into_raw()),
            None => Ok(std::ptr::null_mut()),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_contains<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    key: JByteArray<'l>,
) -> jboolean {
    guard(&mut env, 0, |env| {
        let key = env.convert_byte_array(&key)?;
        Ok(unsafe { store(handle) }.contains(&key).into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_put<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    key: JByteArray<'l>,
    value: JByteArray<'l>,
) {
    guard(&mut env, (), |env| {
        let key = env.convert_byte_array(&key)?;
        let value = env.convert_byte_array(&value)?;
        Ok(unsafe { store(handle) }.put(&key, &value)?)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_update<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    key: JByteArray<'l>,
    value: JByteArray<'l>,
) -> jboolean {
    guard(&mut env, 0, |env| {
        let key = env.convert_byte_array(&key)?;
        let value = env.convert_byte_array(&value)?;
        Ok(unsafe { store(handle) }.update(&key, &value)?.into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_nominori_persistence_io_NativeStore_delete<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    key: JByteArray<'l>,
) -> jboolean {
    guard(&mut env, 0, |env| {
        let key = env.convert_byte_array(&key)?;
        Ok(unsafe { store(handle) }.delete(&key)?.into())
    })
}

/// Defines entry points that take only the handle.
macro_rules! handle_calls {
    ($($name:ident => $body:expr;)*) => {$(
        #[no_mangle]
        pub extern "system" fn $name<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
            guard(&mut env, (), |_| {
                let body: fn(&mut Store) -> Result<(), Error> = $body;
                Ok(body(unsafe { store(handle) })?)
            })
        }
    )*};
}

handle_calls! {
    Java_com_nominori_persistence_io_NativeStore_begin => Store::begin;
    Java_com_nominori_persistence_io_NativeStore_commit => Store::commit;
    Java_com_nominori_persistence_io_NativeStore_rollback => |store| {
        store.rollback();
        Ok(())
    };
    Java_com_nominori_persistence_io_NativeStore_beginGroup => Store::begin_group;
    Java_com_nominori_persistence_io_NativeStore_endGroup => Store::end_group;
    Java_com_nominori_persistence_io_NativeStore_checkpoint => Store::checkpoint;
}
