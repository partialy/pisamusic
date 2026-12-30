use core::ffi::{c_char, c_int, c_void};

#[repr(C)]
pub struct NapiEnvOpaque([u8; 0]);
#[repr(C)]
pub struct NapiValueOpaque([u8; 0]);

pub type NapiEnv = *mut NapiEnvOpaque;
pub type NapiValue = *mut NapiValueOpaque;
pub type NapiCallbackInfo = *mut c_void;
pub type NapiStatus = c_int;
pub type NapiCallback = unsafe extern "C" fn(NapiEnv, NapiCallbackInfo) -> NapiValue;

pub const NAPI_OK: NapiStatus = 0;

#[cfg(windows)]
mod win {
    use super::*;
    use std::sync::OnceLock;

    extern "system" {
        fn GetModuleHandleA(lp_module_name: *const c_char) -> *mut c_void;
        fn GetProcAddress(h_module: *mut c_void, lp_proc_name: *const c_char) -> *mut c_void;
    }

    pub struct NapiFns {
        pub create_function: unsafe extern "C" fn(
            NapiEnv,
            *const c_char,
            usize,
            NapiCallback,
            *mut c_void,
            *mut NapiValue,
        ) -> NapiStatus,
        pub set_named_property:
            unsafe extern "C" fn(NapiEnv, NapiValue, *const c_char, NapiValue) -> NapiStatus,
        pub get_cb_info: unsafe extern "C" fn(
            NapiEnv,
            NapiCallbackInfo,
            *mut usize,
            *mut NapiValue,
            *mut NapiValue,
            *mut *mut c_void,
        ) -> NapiStatus,
        pub get_value_string_utf8:
            unsafe extern "C" fn(NapiEnv, NapiValue, *mut c_char, usize, *mut usize) -> NapiStatus,
        pub get_value_int32: unsafe extern "C" fn(NapiEnv, NapiValue, *mut i32) -> NapiStatus,
        pub create_string_utf8:
            unsafe extern "C" fn(NapiEnv, *const c_char, usize, *mut NapiValue) -> NapiStatus,
        pub get_buffer_info:
            unsafe extern "C" fn(NapiEnv, NapiValue, *mut *mut c_void, *mut usize) -> NapiStatus,
        pub create_buffer_copy: unsafe extern "C" fn(
            NapiEnv,
            usize,
            *const c_void,
            *mut *mut c_void,
            *mut NapiValue,
        ) -> NapiStatus,
        pub throw_error:
            unsafe extern "C" fn(NapiEnv, *const c_char, *const c_char) -> NapiStatus,
    }

    unsafe fn load_sym<T: Copy>(h_main: *mut c_void, h_node: *mut c_void, name: &[u8]) -> T {
        let mut p = GetProcAddress(h_main, name.as_ptr() as *const c_char);
        if p.is_null() && !h_node.is_null() {
            p = GetProcAddress(h_node, name.as_ptr() as *const c_char);
        }
        assert!(!p.is_null(), "missing N-API symbol");
        core::mem::transmute_copy(&p)
    }

    pub fn fns() -> &'static NapiFns {
        static FNS: OnceLock<NapiFns> = OnceLock::new();
        FNS.get_or_init(|| unsafe {
            let h_main = GetModuleHandleA(core::ptr::null());
            let h_node = GetModuleHandleA(b"node.dll\0".as_ptr() as *const c_char);
            NapiFns {
                create_function: load_sym(h_main, h_node, b"napi_create_function\0"),
                set_named_property: load_sym(h_main, h_node, b"napi_set_named_property\0"),
                get_cb_info: load_sym(h_main, h_node, b"napi_get_cb_info\0"),
                get_value_string_utf8: load_sym(h_main, h_node, b"napi_get_value_string_utf8\0"),
                get_value_int32: load_sym(h_main, h_node, b"napi_get_value_int32\0"),
                create_string_utf8: load_sym(h_main, h_node, b"napi_create_string_utf8\0"),
                get_buffer_info: load_sym(h_main, h_node, b"napi_get_buffer_info\0"),
                create_buffer_copy: load_sym(h_main, h_node, b"napi_create_buffer_copy\0"),
                throw_error: load_sym(h_main, h_node, b"napi_throw_error\0"),
            }
        })
    }
}

#[cfg(not(windows))]
mod unix {
    use super::*;

    extern "C" {
        pub fn napi_create_function(
            env: NapiEnv,
            utf8name: *const c_char,
            length: usize,
            cb: NapiCallback,
            data: *mut c_void,
            result: *mut NapiValue,
        ) -> NapiStatus;
        pub fn napi_set_named_property(
            env: NapiEnv,
            object: NapiValue,
            utf8name: *const c_char,
            value: NapiValue,
        ) -> NapiStatus;
        pub fn napi_get_cb_info(
            env: NapiEnv,
            cbinfo: NapiCallbackInfo,
            argc: *mut usize,
            argv: *mut NapiValue,
            this_arg: *mut NapiValue,
            data: *mut *mut c_void,
        ) -> NapiStatus;
        pub fn napi_get_value_string_utf8(
            env: NapiEnv,
            value: NapiValue,
            buf: *mut c_char,
            bufsize: usize,
            result: *mut usize,
        ) -> NapiStatus;
        pub fn napi_get_value_int32(env: NapiEnv, value: NapiValue, result: *mut i32) -> NapiStatus;
        pub fn napi_create_string_utf8(
            env: NapiEnv,
            str: *const c_char,
            length: usize,
            result: *mut NapiValue,
        ) -> NapiStatus;
        pub fn napi_get_buffer_info(
            env: NapiEnv,
            value: NapiValue,
            data: *mut *mut c_void,
            length: *mut usize,
        ) -> NapiStatus;
        pub fn napi_create_buffer_copy(
            env: NapiEnv,
            length: usize,
            data: *const c_void,
            result_data: *mut *mut c_void,
            result: *mut NapiValue,
        ) -> NapiStatus;
        pub fn napi_throw_error(
            env: NapiEnv,
            code: *const c_char,
            msg: *const c_char,
        ) -> NapiStatus;
    }
}

pub unsafe fn napi_create_function(
    env: NapiEnv,
    name: *const c_char,
    length: usize,
    cb: NapiCallback,
    data: *mut c_void,
    result: *mut NapiValue,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().create_function)(env, name, length, cb, data, result)
    }
    #[cfg(not(windows))]
    {
        unix::napi_create_function(env, name, length, cb, data, result)
    }
}

pub unsafe fn napi_set_named_property(
    env: NapiEnv,
    obj: NapiValue,
    name: *const c_char,
    val: NapiValue,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().set_named_property)(env, obj, name, val)
    }
    #[cfg(not(windows))]
    {
        unix::napi_set_named_property(env, obj, name, val)
    }
}

pub unsafe fn napi_get_cb_info(
    env: NapiEnv,
    info: NapiCallbackInfo,
    argc: *mut usize,
    argv: *mut NapiValue,
    this_arg: *mut NapiValue,
    data: *mut *mut c_void,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().get_cb_info)(env, info, argc, argv, this_arg, data)
    }
    #[cfg(not(windows))]
    {
        unix::napi_get_cb_info(env, info, argc, argv, this_arg, data)
    }
}

pub unsafe fn napi_get_value_string_utf8(
    env: NapiEnv,
    val: NapiValue,
    buf: *mut c_char,
    bufsize: usize,
    result: *mut usize,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().get_value_string_utf8)(env, val, buf, bufsize, result)
    }
    #[cfg(not(windows))]
    {
        unix::napi_get_value_string_utf8(env, val, buf, bufsize, result)
    }
}

pub unsafe fn napi_get_value_int32(env: NapiEnv, val: NapiValue, result: *mut i32) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().get_value_int32)(env, val, result)
    }
    #[cfg(not(windows))]
    {
        unix::napi_get_value_int32(env, val, result)
    }
}

pub unsafe fn napi_create_string_utf8(
    env: NapiEnv,
    s: *const c_char,
    len: usize,
    result: *mut NapiValue,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().create_string_utf8)(env, s, len, result)
    }
    #[cfg(not(windows))]
    {
        unix::napi_create_string_utf8(env, s, len, result)
    }
}

pub unsafe fn napi_get_buffer_info(
    env: NapiEnv,
    val: NapiValue,
    data: *mut *mut c_void,
    len: *mut usize,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().get_buffer_info)(env, val, data, len)
    }
    #[cfg(not(windows))]
    {
        unix::napi_get_buffer_info(env, val, data, len)
    }
}

pub unsafe fn napi_create_buffer_copy(
    env: NapiEnv,
    len: usize,
    data: *const c_void,
    result_data: *mut *mut c_void,
    result: *mut NapiValue,
) -> NapiStatus {
    #[cfg(windows)]
    {
        (win::fns().create_buffer_copy)(env, len, data, result_data, result)
    }
    #[cfg(not(windows))]
    {
        unix::napi_create_buffer_copy(env, len, data, result_data, result)
    }
}

pub unsafe fn napi_throw_error(env: NapiEnv, msg: &str) {
    let mut c_msg = Vec::with_capacity(msg.len() + 1);
    c_msg.extend_from_slice(msg.as_bytes());
    c_msg.push(0);
    #[cfg(windows)]
    {
        (win::fns().throw_error)(env, core::ptr::null(), c_msg.as_ptr() as *const c_char);
    }
    #[cfg(not(windows))]
    {
        unix::napi_throw_error(env, core::ptr::null(), c_msg.as_ptr() as *const c_char);
    }
}
