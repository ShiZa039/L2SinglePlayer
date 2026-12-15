// Read-only Win32 helpers: SHA-256 of a file (BCrypt), process names (ToolHelp), listening TCP ports (IpHelper).
// Nothing here opens a process, a connection or a file for writing.

use std::collections::HashMap;
use std::io::{self, Read};
use std::path::Path;

use windows::Win32::Foundation::{
    CloseHandle, ERROR_INSUFFICIENT_BUFFER, ERROR_NOT_SUPPORTED, ERROR_NO_MORE_FILES, HANDLE, NO_ERROR, NTSTATUS,
};
use windows::Win32::NetworkManagement::IpHelper::{
    GetExtendedTcpTable, MIB_TCP6ROW_OWNER_PID, MIB_TCPROW_OWNER_PID, TCP_TABLE_OWNER_PID_LISTENER,
};
use windows::Win32::Networking::WinSock::{AF_INET, AF_INET6};
use windows::Win32::Security::Cryptography::{
    BCryptCreateHash, BCryptDestroyHash, BCryptFinishHash, BCryptHashData, BCRYPT_HASH_HANDLE, BCRYPT_SHA256_ALG_HANDLE,
};
use windows::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS,
};

use crate::text::open_shared;

const HASH_BUFFER: usize = 1024 * 1024;
/// The TCP table grows between the size query and the read; this many tries are enough in practice.
const TABLE_TRIES: usize = 8;

/// A kernel handle closed exactly once, on drop.
struct OwnedHandle(HANDLE);

impl Drop for OwnedHandle {
    fn drop(&mut self) {
        if !self.0.is_invalid() {
            // SAFETY: the handle is owned by this wrapper and still open.
            let _ = unsafe { CloseHandle(self.0) };
        }
    }
}

struct OwnedHash(BCRYPT_HASH_HANDLE);

impl Drop for OwnedHash {
    fn drop(&mut self) {
        // SAFETY: the hash object is owned by this wrapper and still open.
        let _ = unsafe { BCryptDestroyHash(self.0) };
    }
}

fn ntstatus(status: NTSTATUS, what: &str) -> io::Result<()> {
    if status.0 < 0 {
        Err(io::Error::other(format!("{what} failed: NTSTATUS 0x{:08X}", status.0 as u32)))
    } else {
        Ok(())
    }
}

/// SHA-256 of a file in upper-case hex, as step 09 writes it. The file is read in parts with shared access.
pub fn sha256_file(path: &Path) -> io::Result<String> {
    let mut file = open_shared(path)?;
    let mut raw = BCRYPT_HASH_HANDLE::default();
    // SAFETY: the pseudo-handle needs no open / close (Windows 10+); BCrypt allocates the hash object itself.
    ntstatus(unsafe { BCryptCreateHash(BCRYPT_SHA256_ALG_HANDLE, &mut raw, None, None, 0) }, "BCryptCreateHash")?;
    let hash = OwnedHash(raw);
    let mut buffer = vec![0u8; HASH_BUFFER];
    loop {
        let read = file.read(&mut buffer)?;
        if read == 0 {
            break;
        }
        // SAFETY: the slice is valid for its length, the hash object is open.
        ntstatus(unsafe { BCryptHashData(hash.0, &buffer[..read], 0) }, "BCryptHashData")?;
    }
    let mut digest = [0u8; 32];
    // SAFETY: the output slice has the size of a SHA-256 digest.
    ntstatus(unsafe { BCryptFinishHash(hash.0, &mut digest, 0) }, "BCryptFinishHash")?;
    Ok(digest.iter().map(|b| format!("{b:02X}")).collect())
}

/// The only error of Process32NextW that means "that was the last process".
pub fn is_end_of_list(error: &windows::core::Error) -> bool {
    error.code() == ERROR_NO_MORE_FILES.to_hresult()
}

/// pid -> executable name of every process right now (ToolHelp snapshot).
pub fn process_names() -> io::Result<HashMap<u32, String>> {
    // SAFETY: the snapshot handle is owned below; the entry has its size set.
    unsafe {
        let snapshot = OwnedHandle(CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)?);
        let mut entry = PROCESSENTRY32W {
            dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32,
            ..Default::default()
        };
        let mut names = HashMap::new();
        Process32FirstW(snapshot.0, &mut entry)?;
        loop {
            let len = entry.szExeFile.iter().position(|&c| c == 0).unwrap_or(entry.szExeFile.len());
            names.insert(entry.th32ProcessID, String::from_utf16_lossy(&entry.szExeFile[..len]));
            if let Err(e) = Process32NextW(snapshot.0, &mut entry) {
                if is_end_of_list(&e) {
                    break;
                }
                // A list cut in the middle would turn "unknown" into "not running".
                return Err(e.into());
            }
        }
        Ok(names)
    }
}

/// The raw listener table of one address family; the buffer is made of u32, so the rows are aligned.
fn tcp_table(family: u32) -> io::Result<Vec<u32>> {
    let mut size = 0u32;
    let mut buffer: Vec<u32> = Vec::new();
    for _ in 0..TABLE_TRIES {
        let target = (!buffer.is_empty()).then_some(buffer.as_mut_ptr().cast());
        // SAFETY: `size` never exceeds the bytes of the buffer (0 with no buffer: only the size is asked).
        let code = unsafe { GetExtendedTcpTable(target, &mut size, false, family, TCP_TABLE_OWNER_PID_LISTENER, 0) };
        if code == NO_ERROR.0 {
            return Ok(buffer);
        }
        if code != ERROR_INSUFFICIENT_BUFFER.0 {
            return Err(io::Error::from_raw_os_error(code as i32));
        }
        // A little more than asked: new listeners may appear before the next call.
        size = size.saturating_add(1024);
        buffer = vec![0u32; (size as usize).div_ceil(4)];
        size = (buffer.len() * 4) as u32;
    }
    Err(io::Error::other("the TCP table keeps growing"))
}

/// The rows after the leading count, never more than the buffer really holds.
fn table_rows<Row: Copy>(table: &[u32]) -> Vec<Row> {
    let Some((&count, rows)) = table.split_first() else {
        return Vec::new();
    };
    let fits = std::mem::size_of_val(rows) / std::mem::size_of::<Row>();
    // SAFETY: both row types are repr(C) with alignment 4 and no invalid bit patterns; the count is limited to the buffer.
    let rows = unsafe { std::slice::from_raw_parts(rows.as_ptr().cast::<Row>(), fits.min(count as usize)) };
    rows.to_vec()
}

/// dwLocalPort keeps the port in network byte order in its low 16 bits.
fn port_of(raw: u32) -> u16 {
    u16::from_be(raw as u16)
}

/// (port, pid) of the IPv4 listeners.
pub fn listeners_v4() -> io::Result<Vec<(u16, u32)>> {
    let table = tcp_table(u32::from(AF_INET.0))?;
    Ok(table_rows::<MIB_TCPROW_OWNER_PID>(&table).iter().map(|r| (port_of(r.dwLocalPort), r.dwOwningPid)).collect())
}

/// (port, pid) of the IPv6 listeners; a Windows without IPv6 has none.
pub fn listeners_v6() -> io::Result<Vec<(u16, u32)>> {
    let table = match tcp_table(u32::from(AF_INET6.0)) {
        Err(e) if e.raw_os_error() == Some(ERROR_NOT_SUPPORTED.0 as i32) => return Ok(Vec::new()),
        other => other?,
    };
    Ok(table_rows::<MIB_TCP6ROW_OWNER_PID>(&table).iter().map(|r| (port_of(r.dwLocalPort), r.dwOwningPid)).collect())
}
