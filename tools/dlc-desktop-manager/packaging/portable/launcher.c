#define WIN32_LEAN_AND_MEAN
#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#define _WIN32_WINNT 0x0A00
#include <windows.h>
#include <shlobj.h>
#include <strsafe.h>
#include <stdio.h>
#include <stdlib.h>
#include <wchar.h>
#include "payload.h"

#define CAP 32768
#if defined(_M_ARM64) || defined(__aarch64__)
#define JVM_ARCH "aarch64"
#define ARCH_LABEL L"ARM64"
#elif defined(_M_X64) || defined(__x86_64__)
#define JVM_ARCH "amd64"
#define ARCH_LABEL L"x64"
#else
#error A 64-bit Windows build is required
#endif

static wchar_t java[CAP], jar[CAP], command[CAP];
static BOOL selfTest;

static int fail(const wchar_t *en, const wchar_t *zh) {
    const wchar_t *message = PRIMARYLANGID(GetUserDefaultUILanguage()) == LANG_CHINESE ? zh : en;
    if (selfTest) fwprintf(stderr, L"%ls\n", message);
    else MessageBoxW(NULL, message, L"DLC Manager", MB_OK | MB_ICONERROR);
    return 1;
}

static BOOL matchesJava(const wchar_t *home) {
    if (!home || !*home || !((home[1] == L':') && (home[2] == L'\\' || home[2] == L'/'))) return FALSE;
    if (FAILED(StringCchPrintfW(java, CAP, L"%s\\release", home))) return FALSE;
    FILE *release = _wfopen(java, L"rb");
    if (!release) return FALSE;
    BOOL version = FALSE, arch = FALSE;
    char line[512];
    while (fgets(line, sizeof(line), release)) {
        if (!strncmp(line, "JAVA_VERSION=\"", 14)) version = atoi(line + 14) >= 17;
        if (!strncmp(line, "OS_ARCH=\"" JVM_ARCH "\"", sizeof("OS_ARCH=\"" JVM_ARCH "\"") - 1)) arch = TRUE;
    }
    fclose(release);
    if (!version || !arch) return FALSE;
    if (FAILED(StringCchPrintfW(java, CAP, L"%s\\bin\\%s", home, selfTest ? L"java.exe" : L"javaw.exe"))) return FALSE;
    return GetFileAttributesW(java) != INVALID_FILE_ATTRIBUTES;
}

static BOOL registryJava(HKEY hive, const wchar_t *base) {
    HKEY key;
    if (RegOpenKeyExW(hive, base, 0, KEY_READ, &key) != ERROR_SUCCESS) return FALSE;
    BOOL found = FALSE;
    wchar_t version[256], home[CAP];
    for (DWORD i = 0; !found; i++) {
        DWORD len = ARRAYSIZE(version), bytes = sizeof(home);
        if (RegEnumKeyExW(key, i, version, &len, NULL, NULL, NULL, NULL) != ERROR_SUCCESS) break;
        if (RegGetValueW(key, version, L"JavaHome", RRF_RT_REG_SZ, NULL, home, &bytes) == ERROR_SUCCESS) {
            found = matchesJava(home);
        }
    }
    RegCloseKey(key);
    return found;
}

static BOOL findJava(void) {
    wchar_t path[CAP];
    const wchar_t *variables[] = { L"DLC_DESKTOP_JAVA_HOME", L"JAVA_HOME" };
    for (size_t i = 0; i < ARRAYSIZE(variables); i++) {
        DWORD length = GetEnvironmentVariableW(variables[i], path, CAP);
        if (length && length < CAP && matchesJava(path)) return TRUE;
    }
    const wchar_t *keys[] = { L"SOFTWARE\\JavaSoft\\JDK", L"SOFTWARE\\JavaSoft\\JRE",
        L"SOFTWARE\\JavaSoft\\Java Development Kit", L"SOFTWARE\\JavaSoft\\Java Runtime Environment" };
    for (size_t i = 0; i < ARRAYSIZE(keys); i++) {
        if (registryJava(HKEY_CURRENT_USER, keys[i]) || registryJava(HKEY_LOCAL_MACHINE, keys[i])) return TRUE;
    }
    DWORD length = GetEnvironmentVariableW(L"PATH", path, CAP);
    if (length && length < CAP) {
        wchar_t *next = NULL;
        for (wchar_t *dir = wcstok_s(path, L";", &next); dir; dir = wcstok_s(NULL, L";", &next)) {
            if (*dir == L'"') dir++;
            size_t size = wcslen(dir);
            while (size && (dir[size - 1] == L'"' || dir[size - 1] == L'\\')) dir[--size] = 0;
            if (size > 4 && !_wcsicmp(dir + size - 4, L"\\bin")) {
                dir[size - 4] = 0;
                if (matchesJava(dir)) return TRUE;
            }
        }
    }
    PWSTR roaming;
    if (SUCCEEDED(SHGetKnownFolderPath(&FOLDERID_RoamingAppData, 0, NULL, &roaming))) {
        const wchar_t *runtimes[] = { L"java-runtime-delta", L"java-runtime-gamma", L"java-runtime-beta" };
        for (size_t i = 0; i < ARRAYSIZE(runtimes); i++) {
            if (SUCCEEDED(StringCchPrintfW(path, CAP, L"%s\\.minecraft\\runtime\\%s\\windows-x64\\%s",
                roaming, runtimes[i], runtimes[i])) && matchesJava(path)) {
                CoTaskMemFree(roaming);
                return TRUE;
            }
        }
        CoTaskMemFree(roaming);
    }
    return FALSE;
}

static HANDLE verifyJar(const BYTE *data, DWORD size) {
    HANDLE file = CreateFileW(jar, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT | FILE_FLAG_SEQUENTIAL_SCAN, NULL);
    if (file == INVALID_HANDLE_VALUE) return file;
    BY_HANDLE_FILE_INFORMATION info;
    if (GetFileInformationByHandle(file, &info) && !(info.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) &&
        !info.nFileSizeHigh && info.nFileSizeLow == size) {
        BYTE chunk[32768];
        DWORD pos = 0, count;
        while (pos < size && ReadFile(file, chunk, min(sizeof(chunk), size - pos), &count, NULL) && count &&
               !memcmp(data + pos, chunk, count)) pos += count;
        if (pos == size) return file;
    }
    CloseHandle(file);
    return INVALID_HANDLE_VALUE;
}

static HANDLE cacheJar(HINSTANCE app) {
    HRSRC id = FindResourceW(app, MAKEINTRESOURCEW(101), RT_RCDATA);
    if (!id) return INVALID_HANDLE_VALUE;
    DWORD size = SizeofResource(app, id);
    const BYTE *data = (const BYTE *)LockResource(LoadResource(app, id));
    PWSTR local;
    if (!size || !data || FAILED(SHGetKnownFolderPath(&FOLDERID_LocalAppData, 0, NULL, &local)))
        return INVALID_HANDLE_VALUE;
    wchar_t dir[CAP], temp[CAP];
    HRESULT formatted = StringCchPrintfW(dir, CAP, L"%s\\DLC Manager", local);
    CoTaskMemFree(local);
    if (FAILED(formatted)) return INVALID_HANDLE_VALUE;
    if (!CreateDirectoryW(dir, NULL) && GetLastError() != ERROR_ALREADY_EXISTS) return INVALID_HANDLE_VALUE;
    DWORD attributes = GetFileAttributesW(dir);
    if (!(attributes & FILE_ATTRIBUTE_DIRECTORY) || (attributes & FILE_ATTRIBUTE_REPARSE_POINT))
        return INVALID_HANDLE_VALUE;
    if (FAILED(StringCchPrintfW(jar, CAP, L"%s\\desktop-%s.jar", dir, PAYLOAD_ID))) return INVALID_HANDLE_VALUE;
    HANDLE ready = verifyJar(data, size);
    if (ready != INVALID_HANDLE_VALUE) return ready;

    GUID nonce;
    if (FAILED(CoCreateGuid(&nonce)) || FAILED(StringCchPrintfW(temp, CAP, L"%s\\%08lx%04x%04x.tmp",
        dir, nonce.Data1, nonce.Data2, nonce.Data3))) return INVALID_HANDLE_VALUE;
    HANDLE output = CreateFileW(temp, GENERIC_WRITE, 0, NULL, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, NULL);
    if (output == INVALID_HANDLE_VALUE) return INVALID_HANDLE_VALUE;
    DWORD written;
    BOOL ok = WriteFile(output, data, size, &written, NULL) && written == size && FlushFileBuffers(output);
    CloseHandle(output);
    if (!ok || !MoveFileExW(temp, jar, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH)) DeleteFileW(temp);
    return verifyJar(data, size);
}

int WINAPI wWinMain(HINSTANCE app, HINSTANCE previous, PWSTR args, int show) {
    (void)previous;
    (void)show;
    selfTest = !wcscmp(args, L"--self-test");
    if (!findJava()) {
        return fail(L"Install Java 17 or newer for Windows " ARCH_LABEL L" or set JAVA_HOME to its installation folder.",
            L"请安装 Windows " ARCH_LABEL L" 版 Java 17 或更高版本，或将 JAVA_HOME 设为它的安装目录。");
    }
    HANDLE file = cacheJar(app);
    if (file == INVALID_HANDLE_VALUE) {
        return fail(L"Cannot prepare DLC Manager. Check your available space and permission to write to LocalAppData.",
            L"无法启动 DLC 管理器，请检查磁盘剩余空间和本地应用数据目录的写入权限。");
    }
    STARTUPINFOW startup = {0};
    PROCESS_INFORMATION child;
    startup.cb = sizeof(startup);
    HRESULT formatted = StringCchPrintfW(command, CAP, L"\"%s\" -Dfile.encoding=UTF-8 -Dnucleus.optimization.idleGc=true "
        L"-Dnucleus.tao.partialRedraw=true -jar \"%s\" %s", java, jar, args);
    if (FAILED(formatted) || !CreateProcessW(java, command, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &startup, &child)) {
        CloseHandle(file);
        return fail(L"Could not start Java. Check your Java installation.", L"无法启动 Java，请检查 Java 安装目录。");
    }
    CloseHandle(child.hThread);
    DWORD code = 1;
    if (WaitForSingleObject(child.hProcess, INFINITE) == WAIT_OBJECT_0) GetExitCodeProcess(child.hProcess, &code);
    CloseHandle(child.hProcess);
    CloseHandle(file);
    return (int)code;
}
