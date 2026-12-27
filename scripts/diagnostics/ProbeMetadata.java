import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import kotlin.jvm.functions.Function1;
import org.libtorrent4j.*;
import org.libtorrent4j.alerts.*;
import org.libtorrent4j.swig.*;
import org.popcorntime.shared.*;
import org.popcorntime.torrent.NativeTorrentLibrary;
import org.popcorntime.torrent.TorrentListenRoutes;
import org.popcorntime.web.RemoteProvider;
import org.popcorntime.web.ProvidersKt;

/** Optional, networked diagnostic. Output contains aggregate counts only. */
public class ProbeMetadata {
    private static final Pattern QUALITY = Pattern.compile(
        "(?:^|[^a-z0-9])(4320p?|2160p?|1440p?|1080p?|720p?|480p?|360p?|8k|4k|2k)(?![a-z0-9])",
        Pattern.CASE_INSENSITIVE);

    private static String routedInterfaces() throws ReflectiveOperationException {
        return (String) TorrentListenRoutes.class
            .getMethod("listenInterfaces$default", TorrentListenRoutes.class, Function1.class, int.class, Object.class)
            .invoke(null, TorrentListenRoutes.INSTANCE, null, 1, null);
    }

    private static boolean is360p(String filename, String label) {
        Matcher match = QUALITY.matcher(filename == null ? Objects.toString(label, "") : filename);
        if (!match.find() && filename != null) match = QUALITY.matcher(Objects.toString(label, ""));
        return match.find(0) && match.group(1).equalsIgnoreCase("360p");
    }

    private static boolean probe(int index, String magnet, String routes) {
        SessionManager session = new SessionManager();
        Path directory = null;
        AtomicLongArray stats = new AtomicLongArray(4);
        AtomicInteger failed = new AtomicInteger();
        AtomicInteger disconnected = new AtomicInteger();
        ConcurrentHashMap<Integer, AtomicInteger> errors = new ConcurrentHashMap<>();
        AtomicBoolean received = new AtomicBoolean();
        try {
            directory = Files.createTempDirectory("popcorn-metadata-probe-");
            String[] names = {"ses.num_incoming_ext_handshake", "ses.num_outgoing_ext_handshake",
                "ses.num_incoming_metadata", "ses.num_outgoing_metadata"};
            int[] metrics = Arrays.stream(names).mapToInt(libtorrent::find_metric_idx_ex).toArray();
            if (Arrays.stream(metrics).anyMatch(value -> value < 0)) throw new IllegalStateException();
            session.addListener(new AlertListener() {
                public int[] types() {
                    return new int[]{AlertType.SESSION_STATS.swig(), AlertType.METADATA_FAILED.swig(),
                        AlertType.METADATA_RECEIVED.swig(), AlertType.PEER_DISCONNECTED.swig(),
                        AlertType.PEER_ERROR.swig()};
                }
                public void alert(Alert<?> alert) {
                    if (alert instanceof SessionStatsAlert statsAlert) {
                        for (int i = 0; i < metrics.length; i++) stats.set(i, statsAlert.value(metrics[i]));
                    }
                    if (alert.type() == AlertType.METADATA_FAILED) failed.incrementAndGet();
                    if (alert.type() == AlertType.METADATA_RECEIVED) received.set(true);
                    if (alert instanceof PeerDisconnectedAlert peer) {
                        disconnected.incrementAndGet();
                        errors.computeIfAbsent(peer.error().getValue(), key -> new AtomicInteger()).incrementAndGet();
                    }
                    if (alert instanceof PeerErrorAlert peer) {
                        errors.computeIfAbsent(peer.error().getValue(), key -> new AtomicInteger()).incrementAndGet();
                    }
                }
            });
            SessionParams settings = new SessionParams();
            if (routes != null) {
                SettingsPack pack = settings.getSettings();
                pack.listenInterfaces(routes);
                settings.setSettings(pack);
            }
            session.start(settings);
            error_code error = new error_code();
            AddTorrentParams params = new AddTorrentParams(libtorrent.parse_magnet_uri(magnet, error));
            if (error.value() != 0) throw new IllegalArgumentException();
            params.setSavePath(directory.toString());
            // Reproduce the preparation mode used during the recorded diagnostic.
            params.setFlags(params.getFlags().and_(TorrentFlags.AUTO_MANAGED.inv())
                .and_(TorrentFlags.PAUSED.inv()).or_(TorrentFlags.UPLOAD_MODE));
            Sha1Hash hash = params.getInfoHashes().getBest();
            session.swig().async_add_torrent(params.swig());
            int maxPeers = 0, maxSeeds = 0, maxExtension = 0, maxHandshake = 0;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime() < until && !received.get()) {
                Thread.sleep(1000);
                TorrentHandle handle = session.find(hash);
                if (handle == null || !handle.isValid()) continue;
                TorrentStatus status = handle.status(true);
                if (status.hasMetadata()) {
                    received.set(true);
                    break;
                }
                int extension = 0, handshake = 0;
                for (PeerInfo peer : handle.peerInfo()) {
                    int flags = peer.flags();
                    if ((flags & peer_info.supports_extensions.to_int()) != 0) extension++;
                    if ((flags & peer_info.handshake.to_int()) != 0) handshake++;
                }
                maxPeers = Math.max(maxPeers, status.numPeers());
                maxSeeds = Math.max(maxSeeds, status.numSeeds());
                maxExtension = Math.max(maxExtension, extension);
                maxHandshake = Math.max(maxHandshake, handshake);
            }
            System.out.println("SOURCE=" + index + " metadata=" + received.get() + " maxPeers=" + maxPeers
                + " maxSeeds=" + maxSeeds + " maxExtensionFlag=" + maxExtension + " maxHandshake=" + maxHandshake
                + " extIn=" + stats.get(0) + " extOut=" + stats.get(1) + " metadataIn=" + stats.get(2)
                + " metadataOut=" + stats.get(3) + " metadataFailed=" + failed.get()
                + " disconnects=" + disconnected.get() + " peerErrorCodes=" + new TreeMap<>(errors));
            return true;
        } catch (Exception failure) {
            System.out.println("SOURCE=" + index + " probeFailure=" + failure.getClass().getSimpleName());
            return false;
        } finally {
            try { if (session.isRunning()) session.stop(); } catch (Exception ignored) { }
            if (directory != null) {
                try (var files = Files.walk(directory)) {
                    files.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                    });
                } catch (Exception ignored) { }
            }
        }
    }

    public static void main(String[] args) {
        int result = 0;
        try {
            RemoteProvider provider = new RemoteProvider("https://v3-cinemeta.strem.io", "https://torrentio.strem.fun", true);
            var titles = provider.catalog(TitleType.MOVIE, "Ray Gunn", 1);
            CatalogTitle title = titles.stream()
                .filter(item -> "Ray Gunn".equalsIgnoreCase(item.getTitle()) && item.getYear() != null
                    && item.getYear().contains("2026"))
                .findFirst().orElseGet(() -> titles.stream()
                    .filter(item -> "Ray Gunn".equalsIgnoreCase(item.getTitle())).findFirst().orElse(null));
            if (title == null) {
                System.out.println("TITLE_NOT_FOUND");
                System.exit(1);
            }
            var sources = provider.streams(TitleType.MOVIE, title.getId());
            List<String> magnets = new ArrayList<>();
            Set<String> identities = new HashSet<>();
            int count = 0;
            for (var source : sources) {
                if (!is360p(source.getFilename(), source.getLabel()) || source.getMagnet() == null) continue;
                count++;
                String identity = ProvidersKt.torrentIdentity(source);
                if (identity != null && identities.add(identity)) magnets.add(source.getMagnet());
            }
            System.out.println("PROVIDER_360=" + count + " DISTINCT=" + magnets.size());
            if (magnets.isEmpty()) System.exit(1);
            NativeTorrentLibrary.INSTANCE.configure();
            String routes = routedInterfaces();
            ExecutorService executor = Executors.newFixedThreadPool(2);
            List<Future<Boolean>> tasks = new ArrayList<>();
            try {
                for (int i = 0; i < Math.min(2, magnets.size()); i++) {
                    int index = i + 1;
                    String magnet = magnets.get(i);
                    tasks.add(executor.submit(() -> probe(index, magnet, routes)));
                }
                for (Future<Boolean> task : tasks) if (!task.get(25, TimeUnit.SECONDS)) result = 1;
            } finally {
                executor.shutdownNow();
            }
        } catch (Exception failure) {
            System.out.println("PROVIDER_OR_SETUP_FAILURE=" + failure.getClass().getSimpleName());
            result = 1;
        }
        if (result != 0) System.exit(result);
    }
}
