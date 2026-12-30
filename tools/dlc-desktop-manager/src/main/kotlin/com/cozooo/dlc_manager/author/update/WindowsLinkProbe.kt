package com.cozooo.dlc_manager.author.update

import java.io.IOException
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class WindowsLinkProbe : AutoCloseable {
    private val process = ProcessBuilder(
        Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString(),
        "-NoProfile", "-NonInteractive", "-EncodedCommand", encodedScript,
    ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    private val replies = LinkedBlockingQueue<String>()
    private val requests = process.outputStream.bufferedWriter(Charsets.US_ASCII)

    init {
        thread(isDaemon = true, name = "DLC Windows link probe") {
            try {
                process.inputStream.bufferedReader(Charsets.US_ASCII).useLines { lines ->
                    lines.forEach { replies.add(it) }
                }
            } catch (_: IOException) {
            } finally {
                replies.add("EOF")
            }
        }
    }

    @Synchronized
    fun isLinked(path: Path): Boolean {
        checkAuthorTask()
        val name = path.toAbsolutePath().normalize().toString()
        requests.write(Base64.getEncoder().encodeToString(name.toByteArray(Charsets.UTF_16LE)))
        requests.newLine()
        requests.flush()
        return when (val response = replies.poll(30, TimeUnit.SECONDS)) {
            "0" -> false
            "1" -> true
            null -> throw IOException("Windows link check timed out: $path")
            "EOF" -> throw IOException("Windows link helper stopped while checking $path")
            else -> throw IOException("Cannot check links for $path (Windows: $response)")
        }
    }

    override fun close() {
        process.destroyForcibly()
    }

    private companion object {
        val encodedScript = Base64.getEncoder().encodeToString(
            """
            ${'$'}ErrorActionPreference = 'Stop'
            Add-Type -TypeDefinition @'
            using System;
            using System.Runtime.InteropServices;
            using Microsoft.Win32.SafeHandles;

            public static class DlcFileLinks {
                [StructLayout(LayoutKind.Sequential)]
                struct FileInfo {
                    public uint Attributes;
                    public System.Runtime.InteropServices.ComTypes.FILETIME Created, Accessed, Written;
                    public uint VolumeId, SizeHigh, SizeLow, LinkCount, IndexHigh, IndexLow;
                }

                [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
                static extern SafeFileHandle CreateFileW(string name, uint access, uint share, IntPtr security,
                    uint mode, uint flags, IntPtr template);

                [DllImport("kernel32.dll", SetLastError = true)]
                static extern bool GetFileInformationByHandle(SafeFileHandle file, out FileInfo info);

                static string Inspect(string name) {
                    if (name.StartsWith(@"\\", StringComparison.Ordinal))
                        name = @"\\?\UNC\" + name.Substring(2);
                    else name = @"\\?\" + name;

                    using (var file = CreateFileW(name, 0, 7, IntPtr.Zero, 3, 0x02200000, IntPtr.Zero)) {
                        FileInfo info;
                        if (file.IsInvalid || !GetFileInformationByHandle(file, out info))
                            return "error " + Marshal.GetLastWin32Error();
                        if ((info.Attributes & 0x400) != 0) return "1";
                        if ((info.Attributes & 0x10) != 0) return "0";
                        if (info.LinkCount == 0) return "missing link count";
                        return info.LinkCount > 1 ? "1" : "0";
                    }
                }

                public static void Run() {
                    string line;
                    while ((line = Console.ReadLine()) != null) {
                        Console.WriteLine(Inspect(System.Text.Encoding.Unicode.GetString(Convert.FromBase64String(line))));
                    }
                }
            }
            '@
            [DlcFileLinks]::Run()
            """.trimIndent().toByteArray(Charsets.UTF_16LE),
        )
    }
}
