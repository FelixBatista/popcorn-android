package org.popcorntime.web

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.Executors

private fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

fun main() {
    val host = env("WEB_HOST") ?: "0.0.0.0"
    val port = (env("WEB_PORT") ?: "8787").toIntOrNull()?.takeIf { it in 0..65535 }
        ?: error("WEB_PORT deve estar entre 0 e 65535.")
    val dataDirectory = env("WEB_DATA_DIR")?.let(Path::of) ?: run {
        val home = System.getProperty("user.home")
        val base = if (System.getProperty("os.name").startsWith("Windows", true)) {
            env("LOCALAPPDATA")?.let(Path::of) ?: Path.of(home, "AppData", "Local")
        } else {
            env("XDG_DATA_HOME")?.let(Path::of) ?: Path.of(home, ".local", "share")
        }
        base.resolve("popcorntime-web")
    }
    val provider = env("WEB_FIXTURES")?.let { FixtureProvider(Path.of(it)) } ?: RemoteProvider(
        env("WEB_CATALOG_URL") ?: "https://v3-cinemeta.strem.io",
        env("WEB_STREAMS_URL") ?: "https://torrentio.strem.fun",
    )
    val sessions = Sessions(dataDirectory.toAbsolutePath().normalize())
    val adaptive = AdaptiveWeb(dataDirectory)
    val app = HttpApp(provider, SourceRegistry(), sessions, env("WEB_ROOT")?.let(Path::of), env("WEB_ALLOWED_HOSTS").orEmpty(), adaptive)
    val server = try {
        HttpServer.create(InetSocketAddress(host, port), 32)
    } catch (e: Exception) {
        sessions.close()
        throw e
    }
    val executor = Executors.newFixedThreadPool(16)
    server.executor = executor
    server.createContext("/") { exchange -> app.handle(exchange) }
    Runtime.getRuntime().addShutdownHook(Thread {
        server.stop(0)
        adaptive.close()
        sessions.close()
        executor.shutdownNow()
    })
    server.start()
    println("Popcorn Time Web listening on http://$host:${server.address.port}")
}
