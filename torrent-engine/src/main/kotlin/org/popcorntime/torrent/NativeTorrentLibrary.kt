package org.popcorntime.torrent

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/** Loads the packaged x64 JNI library before libtorrent4j initializes its SWIG bindings. */
internal object NativeTorrentLibrary {
    @Synchronized
    fun configure() {
        val property = "libtorrent4j.jni.path"
        if (!System.getProperty(property).isNullOrBlank()) return
        val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)
        check(arch == "amd64" || arch == "x86_64") { "Desktop torrent support requires x86-64" }
        val os = System.getProperty("os.name").lowercase(Locale.ROOT)
        val name = when {
            os.contains("windows") -> "libtorrent4j.dll"
            os.contains("linux") -> "libtorrent4j.so"
            else -> error("Unsupported desktop operating system: " + os)
        }
        val resource = "/lib/x86_64/" + name
        val stream = NativeTorrentLibrary::class.java.getResourceAsStream(resource)
            ?: error("Missing native torrent library: " + resource)
        val directory = Files.createTempDirectory("popcorntime-jni-").toFile()
        directory.deleteOnExit()
        val target = directory.toPath().resolve(name)
        stream.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        target.toFile().deleteOnExit()
        System.setProperty(property, target.toAbsolutePath().toString())
    }
}
