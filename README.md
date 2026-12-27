# Popcorn Time

Cliente para Android, Android TV e desktop em desenvolvimento. A base veio de [popcorn-time-ru/popcorn-android](https://github.com/popcorn-time-ru/popcorn-android), com contribuições do [fork de rajaiitp](https://github.com/rajaiitp/popcorntime).

O Plano 0 migra o código próprio para Kotlin, compartilha regras com Kotlin Multiplatform e acrescenta uma aplicação Compose Desktop para Linux e Windows. Os aplicativos Android preservam a navegação e os identificadores existentes. A arquitetura e os limites de validação estão em [docs/plan-0.md](docs/plan-0.md).

O Plano 1 aprimora a reprodução, o streaming por torrent e a medição de desempenho no Android e Android TV. Consulte [a validação](docs/plan-1-validation.md) e [os testes reproduzíveis](benchmarks/README.md).

## Estrutura

| Módulo | Responsabilidade |
| --- | --- |
| `shared` | Modelos, catálogo, URLs, política de reprodução, seleção de arquivos e cálculo de buffer em Kotlin multiplataforma. |
| `shared-ui` | Componentes Compose compartilhados e integração com views Android. |
| `mobile`, `tv` | Aplicativos Android para toque e controle remoto. |
| `base` | Serviços e integrações Android, incluindo provedores, VLC e persistência. |
| `stream-torrent`, `stream-server` | Transferência e servidor HTTP locais no Android. |
| `torrent-engine` | Transferência e servidor HTTP de intervalos no desktop. |
| `desktop` | Interface Compose Desktop, catálogo, reprodução VLC e fila de downloads. |
| `web/server`, `web/client` | Servidor local JVM e interface para navegadores. |

## Navegador

Com o JDK e o Android SDK configurados conforme a seção Ambiente, gere a distribuição e inicie o servidor local.

```bash
./gradlew :web-server:installDist
./scripts/web-service.sh start
```

Abra `http://127.0.0.1:8787` no servidor ou use o endereço IP do servidor na rede local, com a porta `8787`. O serviço não possui autenticação e deve ficar restrito a uma rede confiável. Para limitar o acesso à própria máquina, inicie com `WEB_HOST=127.0.0.1 ./scripts/web-service.sh start`. A porta pode ser alterada com `WEB_PORT`.

```bash
./scripts/web-service.sh status
./scripts/web-service.sh stop
```

Consulte [web/README.md](web/README.md) para detalhes de configuração e testes. A reprodução depende dos formatos e codecs aceitos pelo navegador.

## Identidade visual

Web, Android, Android TV e desktop compartilham a paleta e as regras de resolução. Consulte [a identidade visual compartilhada](design/README.md) para atualizar as cores e executar as verificações.

## Ambiente

Instale Git e JDK 17. Para compilar os aplicativos Android e executar o Gradle do projeto, instale o Android SDK com a plataforma `android-36` e as ferramentas `35.0.0`. Configure `ANDROID_HOME` ou o arquivo local `local.properties`. O wrapper fixa a versão do Gradle e verifica a soma de verificação.

O Android mínimo é 5.0, API 21. As bibliotecas JNI incluem ARM de 32 e 64 bits, x86 e x86_64. A origem e o procedimento de reconstrução estão em [native/android/README.md](native/android/README.md).

## Compilar e testar Android

```bash
./gradlew :base:testDebugUnitTest :stream-torrent:testDebugUnitTest :shared:desktopTest
./gradlew :mobile:assembleDebug :tv:assembleDebug :mobile:assembleDebugAndroidTest
./gradlew :mobile:lintDebug :tv:lintDebug
```

Para executar testes instrumentados, conecte um emulador ou dispositivo autorizado ao ADB e execute `./gradlew :mobile:connectedDebugAndroidTest`. Os testes de torrent e reprodução usam dados sintéticos locais. O vídeo de teste é silencioso e pode ser regenerado com `scripts/generate-test-video.sh` e FFmpeg.

```bash
adb install -r mobile/build/outputs/apk/debug/mobile-debug.apk
adb install -r tv/build/outputs/apk/debug/tv-debug.apk
```

Na Mi Box com Android de 32 bits, é possível gerar uma variante otimizada para teste.

```bash
./gradlew -PtvAbi=armeabi-v7a :tv:assembleOptimized
adb install -r tv/build/outputs/apk/optimized/tv-optimized.apk
```

A variante otimizada usa a chave de depuração e o identificador `org.popcorntime.android.modern.tv.dev`. Para distribuição, gere `:mobile:assembleRelease` e `:tv:assembleRelease` e configure a assinatura da organização antes de instalar ou publicar os APKs de release.

## Desktop

Linux x64 precisa do VLC 3 e dos plugins de reprodução disponíveis no sistema. No Windows x64, prepare o runtime fixado do VLC para gerar o instalador. O aplicativo procura o VLC instalado ou o runtime incluído nos recursos da distribuição.

```bash
./gradlew :desktop:run
./gradlew :shared:desktopTest :torrent-engine:test :desktop:test
./scripts/package-deb.sh
./scripts/smoke-desktop.sh
```

O script Debian adiciona as dependências do VLC aos metadados do pacote. A distribuição gerada depende das bibliotecas da versão Linux usada na compilação.
O teste da janela empacotada exige `xvfb`, `x11-utils` e `dpkg-deb`. Em sessões Linux sem suporte OpenGL, a interface pode ser iniciada com `SKIKO_RENDER_API=SOFTWARE_COMPAT`.

No Windows, com PowerShell e WiX Toolset 3.14 disponíveis, execute os comandos abaixo.

```powershell
./scripts/prepare-vlc-windows.ps1
./gradlew.bat :desktop:packageMsi '-PvlcResources=build/vlc-resources'
```

O script baixa o arquivo oficial do VLC e verifica o SHA-256 fixado. O fluxo de CI em `.github/workflows/desktop-build.yml` inclui testes nativos e empacotamento para os dois sistemas.

## Serviços e privacidade

O catálogo usa serviços compatíveis com Cinemeta e Torrentio. Os endereços podem ser configurados no aplicativo. A busca e os identificadores dos títulos são enviados aos serviços configurados. A disponibilidade depende de terceiros.

No Android, as legendas do OpenSubtitles exigem uma chave de consumidor nas configurações. A chave fica nas preferências privadas do aplicativo sem criptografia adicional. A transferência por torrent pode compartilhar dados e expor seu endereço IP aos participantes. Use conteúdo para o qual você tenha autorização.

## Licenças

O código principal é distribuído sob GPLv3 conforme `LICENSE.txt`. Consulte `NOTICE.md` e os avisos de cada dependência antes de redistribuir.
