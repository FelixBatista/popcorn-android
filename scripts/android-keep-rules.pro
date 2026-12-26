# JNI entry points and native callbacks must retain their names.
-keep class org.videolan.libvlc.** { *; }
-keep class org.libtorrent4j.** { *; }
# Jackson's model properties and Android parcelables are accessed reflectively.
-keep class butter.droid.base.providers.media.models.** { *; }
-keep class butter.droid.base.torrent.StreamInfo { *; }
-keep class butter.droid.base.utils.PrefUtils { *; }
# Connect SDK instantiates discovery providers and services through reflection.
-keep class com.connectsdk.discovery.provider.CastDiscoveryProvider { public <init>(android.content.Context); }
-keep class com.connectsdk.discovery.provider.SSDPDiscoveryProvider { public <init>(android.content.Context); }
-keep class com.connectsdk.discovery.provider.ZeroconfDiscoveryProvider { public <init>(android.content.Context); }
-keep class com.connectsdk.discovery.provider.FireTVDiscoveryProvider { public <init>(android.content.Context); }
-keepclasseswithmembers,allowoptimization class com.connectsdk.service.* {
    public static com.connectsdk.discovery.DiscoveryFilter discoveryFilter();
}
-keepclassmembers class com.connectsdk.service.* {
    public <init>(com.connectsdk.service.config.ServiceDescription, com.connectsdk.service.config.ServiceConfig);
    public <init>(com.connectsdk.service.config.ServiceConfig);
}
-keepnames class com.connectsdk.service.config.ServiceDescription
-keepnames class com.connectsdk.service.config.ServiceConfig
-keepclasseswithmembers,allowoptimization class com.connectsdk.service.config.** {
    public <init>(org.json.JSONObject);
}
# The optional Fire TV SDK references these Android platform crypto classes.
-dontwarn com.android.org.bouncycastle.asn1.x509.X509Name
-dontwarn com.android.org.bouncycastle.jce.provider.BouncyCastleProvider
-dontwarn com.android.org.bouncycastle.x509.X509V3CertificateGenerator
# The TV benchmark hides the overlay before injecting a remote-control event.
-keepnames class butter.droid.tv.fragments.TVPlaybackOverlayFragment
-keepclassmembers class androidx.leanback.app.PlaybackSupportFragment {
    public void hideControlsOverlay(boolean);
}
# EventBus 2 discovers subscribers by their public method names.
-keepclassmembers class * {
    public void onEvent*(...);
}
# Benchmark harness uses the public, redacted diagnostic entry point.
-keepnames class **.*VideoPlayerFragment
-keepclassmembers class butter.droid.base.fragments.BaseVideoPlayerFragment {
    public java.lang.String getBenchmarkSnapshot();
    public java.lang.String getBenchmarkTrace();
    public void bindTorrentService(...);
    public void seekTo(long);
    public void play();
    public void pause();
}
-keepclassmembers class butter.droid.activities.VideoPlayerActivity {
    public void onTorrentServiceConnected();
}
-keepclassmembers class butter.droid.tv.activities.TVVideoPlayerActivity {
    public void onTorrentServiceConnected();
}
-keepclassmembers class androidx.fragment.app.FragmentActivity {
    public androidx.fragment.app.FragmentManager getSupportFragmentManager();
}
-keepclassmembers class androidx.fragment.app.FragmentManager {
    public java.util.List getFragments();
}
