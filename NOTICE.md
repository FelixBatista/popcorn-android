This product includes the following libraries:

* [Android-DirectoryChooser](https://github.com/passy/Android-DirectoryChooser) - A directory chooser library for Android

* [Android Support Library](http://developer.android.com/tools/support-library/index.html) - Google's support library

* [google-gson](https://code.google.com/p/google-gson/) - A Java library to convert JSON to Java objects and vice-versa

* [HoloColorPicker](https://github.com/LarsWerkman/HoloColorPicker) - An Android Holo themed colorpicker designed by Marie Schweiz

* [ParallaxScroll](https://github.com/nirhart/ParallaxScroll) - Parallax ScrollView and ListView for Android

* [Picasso](http://square.github.io/picasso/) - A powerful image downloading and caching library for Android

* [OkHttp](http://square.github.io/okhttp/) - An HTTP & SPDY client for Android and Java applications

* [VLC](http://git.videolan.org/?p=vlc-ports/android.git;a=tree) - The mediaplayer that outrules everyone

* [CircleImageView](https://github.com/hdodenhof/CircleImageView) - A circular ImageView for Android

* [PagerSlidingTabStrip](https://github.com/jpardogo/PagerSlidingTabStrip) - The Material version

* [ChangeLogLib](https://github.com/gabrielemariotti/changeloglib) - Android Library to display your changelog

* [Android-RobotoTextView](https://github.com/johnkil/Android-RobotoTextView) - Implementation of a TextView and all its direct/indirect subclasses with native support for the Roboto fonts

* [AndroidSlidingUpPanel](https://github.com/umano/AndroidSlidingUpPanel) - This library provides a simple way to add a draggable sliding up panel (popularized by Google Music and Google Maps) to your Android application.

* [trakt-java](https://github.com/UweTrottmann/trakt-java) - A Java wrapper around the trakt v2 API using retrofit.

* [ConnectSDK](http://connectsdk.com) - Connect SDK is an open source framework that connects your mobile apps with multiple media device platforms.

* [Timber](https://github.com/JakeWharton/timber) - Logging made easy

* [AndroidAsync](https://github.com/koush/AndroidAsync) - Asynchronous socket, http (client+server), websocket, and socket.io library for android. Based on nio, not threads.

* [TorrentStream-Android](https://github.com/sv244/TorrentStream-Android) - Torrent streaming on Android

* [aXMLRPC](https://github.com/timroes/aXMLRPC) - XML-RPC on Android
## Componentes da modernização

* [TorrentStreamServer-Android](https://github.com/julyworlds/TorrentStreamServer-Android) e [TorrentStream-Android](https://github.com/julyworlds/TorrentStream-Android) fornecem o código adaptado em `stream-server` e `stream-torrent`. A licença Apache 2.0 está em `third_party/Apache-2.0.txt`. As revisões históricas de origem são preservadas no submódulo e no histórico do projeto.
* [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) está incluído no servidor de streaming. Os avisos e as condições de redistribuição constam em `third_party/NanoHTTPD-LICENSE.txt`.
* [libtorrent4j](https://github.com/aldenml/libtorrent4j) e [libtorrent](https://github.com/arvidn/libtorrent) fornecem o mecanismo de transferência.
* [LibVLC para Android](https://code.videolan.org/videolan/libvlc-android) fornece a reprodução. Consulte os termos e os arquivos de licença das versões distribuídas.

## Distribuição multiplataforma

* As bibliotecas JNI Android são construídas a partir de [libtorrent4j 2.1.0-39](https://github.com/aldenml/libtorrent4j/tree/da7d2403f06a0939bc2c51a88e67a6c4a85512ef), libtorrent, Boost, OpenSSL e dependências incluídas. Os avisos estão em `native/android/licenses/` e o procedimento de reconstrução em `native/android/README.md`.
* O desktop usa [vlcj](https://github.com/caprica/vlcj) e [VLC](https://www.videolan.org/vlc/). O script Windows preserva os avisos fornecidos no arquivo de distribuição do VLC.
* Kotlin e Compose Multiplatform são distribuídos sob suas respectivas licenças nos artefatos upstream.
