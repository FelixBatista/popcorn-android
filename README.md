# Popcorn Time para Android e Android TV

Projeto de modernização do cliente Android de código aberto [popcorn-time-ru/popcorn-android](https://github.com/popcorn-time-ru/popcorn-android), com partes aproveitadas do [fork de rajaiitp](https://github.com/rajaiitp/popcorntime). Esta versão é uma adaptação independente e ainda precisa de validação em aparelhos físicos antes de uma distribuição pública.

## Aplicativos

- `mobile` contém a interface para celulares e tablets.
- `tv` contém a interface Android TV com navegação pelo controle remoto e entrada no launcher de TV. É destinada a Mi Box e Xiaomi TV Box com Android TV ou Google TV.
- `base` reúne catálogo, busca, reprodução, legendas e downloads.
- `stream-server` e `stream-torrent` contêm cópias adaptadas dos submódulos de streaming e integram o libtorrent4j.

Os APKs universais incluem bibliotecas para ARM de 32 e 64 bits, x86 e x86_64. O Android mínimo é 5.0 (API 21), com alvo de compilação 36 e alvo de execução 35.

## Preparar o ambiente

Instale Git, JDK 17 e o Android SDK com a plataforma `android-36` e as ferramentas de compilação `35.0.0`. Configure `ANDROID_HOME` para o diretório do SDK ou indique-o em `local.properties`.

O código necessário dos antigos submódulos está incluído nos módulos de streaming. Os submódulos originais são opcionais e servem para consultar as revisões de origem.

```bash
./gradlew :base:testDebugUnitTest :mobile:assembleDebug :tv:assembleDebug
```

No Windows, use `gradlew.bat` no lugar de `./gradlew`. O wrapper baixa a versão fixada do Gradle e verifica sua soma SHA-256.

## Instalar

Os builds de depuração são assinados automaticamente com a chave de depuração. Com um dispositivo autorizado no ADB, execute o comando correspondente.

```bash
adb install -r mobile/build/outputs/apk/debug/mobile-debug.apk
adb install -r tv/build/outputs/apk/debug/tv-debug.apk
```

Para testar na Mi Box com Android de 32 bits, gere a versão otimizada.

```bash
./gradlew -PtvAbi=armeabi-v7a :tv:assembleOptimized
adb install -r tv/build/outputs/apk/optimized/tv-optimized.apk
```

Essa variante usa a chave de depuração para atualizar a instalação de teste com o identificador `org.popcorntime.android.modern.tv.dev`. Ela desativa a depuração do aplicativo e mantém as otimizações do Android habilitadas. Omita `-PtvAbi` para incluir todas as arquiteturas.

Na TV, habilite as opções de desenvolvedor e a depuração ADB conforme o modelo. Conecte o dispositivo pelo ADB antes de instalar. Também é possível transferir o APK da TV e instalá-lo por um gerenciador de arquivos autorizado pelo aparelho.

Para gerar as versões de distribuição, execute `./gradlew :mobile:assembleRelease :tv:assembleRelease`. Os arquivos em `mobile/build/outputs/apk/release/` e `tv/build/outputs/apk/release/` saem sem assinatura. Configure a chave de assinatura da sua organização antes de distribuir ou atualizar uma instalação de produção.

## Serviços online

Em **Configurações**, abra **Serviços online** para configurar o catálogo compatível com Stremio, o resolvedor de streams compatível com Torrentio e, opcionalmente, o catálogo de anime legado. Um campo de URL vazio desativa o respectivo serviço. O padrão usa Cinemeta para metadados e um serviço público compatível com Torrentio para localizar streams. A disponibilidade depende de serviços externos e pode mudar. A busca e os identificadores de títulos são enviados aos serviços configurados.

Os streams de episódios são consultados quando o episódio é selecionado. Trailers do YouTube são abertos no aplicativo ou navegador disponível no aparelho.

As legendas usam a API REST do OpenSubtitles. Informe sua chave de consumidor nas configurações para habilitá-las. A chave fica nas preferências privadas do aplicativo sem criptografia adicional. A cópia de segurança automática do aplicativo está desativada.

A transferência por torrent pode compartilhar dados com outros participantes e expor seu endereço IP. Use apenas conteúdo para o qual você tenha autorização e verifique as regras aplicáveis na sua região.

## Validação e limites

As recomendações por notificação na TV podem ser ativadas nas configurações. A exibição depende do suporte do launcher e da permissão de notificações.

Os testes unitários cobrem a validação de endpoints, a montagem de URLs do catálogo, a leitura das respostas de legendas e o cálculo do trecho contínuo disponível do vídeo. A interface de celular foi exercitada em emulador Android 35, e a de TV em emulador Android TV 36 com controle direcional. A versão otimizada foi testada em uma Xiaomi Mi Box física com torrents locais de vídeo H.264 1080p e HEVC de 10 bits em 4K. A disponibilidade de decodificadores e a velocidade da rede variam entre aparelhos. O fluxo de legendas com uma chave real ainda precisa ser validado.

A integração com libtorrent preserva os rastreadores e os dados de arquivos v2. O servidor usa o tamanho informado pelos metadados durante a reprodução.

Ainda existem avisos de APIs deprecadas em partes herdadas, sobretudo na interface e nas bibliotecas antigas. Eles podem ser examinados com `./gradlew :mobile:lintDebug :tv:lintDebug`. O projeto mantém as integrações antigas necessárias à compatibilidade enquanto essas partes são migradas gradualmente.

## Licenças

O código principal é distribuído sob GPLv3, conforme `LICENSE.txt`. Os submódulos e bibliotecas têm suas próprias licenças. Consulte `NOTICE.md` e os avisos nos respectivos projetos antes de redistribuir.
