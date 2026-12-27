# Popcorn Time no navegador

A interface em `web/client` é servida pelo módulo JVM `web/server`. O navegador acessa a API na mesma origem, e o servidor local cuida do catálogo e das sessões de reprodução.

## Executar

Use JDK 17 ou superior e o Gradle Wrapper do projeto. A configuração Gradle também carrega os módulos Android e pode exigir o Android SDK descrito no [README principal](../README.md).

O motor de torrents empacotado para desktop requer Linux ou Windows x86-64.

No Linux, o launcher e os comandos Gradle carregam `libjsig.so` do JDK antes da JVM para que os handlers de sinal do libtorrent e do HotSpot coexistam. Se o arquivo estiver ausente, o comando emite um aviso. No Windows, essa configuração não é necessária.

```bash
WEB_HOST=127.0.0.1 WEB_PORT=8787 ./gradlew :web-server:run
```

Abra [http://127.0.0.1:8787](http://127.0.0.1:8787). Encerre o servidor com Ctrl+C. Para compilar e executar os testes do módulo, use `./gradlew :web-server:build`.

No Linux, a distribuição pode continuar em execução após fechar o terminal.

```bash
./gradlew :web-server:installDist
./scripts/web-service.sh start
./scripts/web-service.sh status
./scripts/web-service.sh stop
```

O serviço registra a saída em `~/.local/state/popcorntime-web/server.log`. Se `XDG_STATE_HOME` estiver definido, o log fica nesse diretório.

O catálogo e as fontes podem consultar serviços externos. Use apenas mídia para a qual você tenha autorização. A reprodução por torrent pode compartilhar dados e expor seu IP aos participantes. A compatibilidade de vídeo e áudio depende dos codecs suportados pelo navegador.

O motor grava os dados de torrents em `WEB_DATA_DIR/downloads`. No Linux, o diretório padrão é `~/.local/share/popcorntime-web/downloads`, salvo configuração de `XDG_DATA_HOME`. Os arquivos parciais permanecem no disco após fechar o player. Verifique o espaço disponível e remova-os manualmente quando não forem mais necessários. Vídeos com codecs incompatíveis podem exigir a escolha de outra fonte.

Na reprodução por torrent, a tela de preparação mostra a busca de metadados e o carregamento do prefixo de peças verificadas. O player é conectado quando esse prefixo está pronto. A reserva inicial mira 2 MiB e usa no máximo oito peças. O motor também prioriza as peças finais para leitura de índices MP4 e mantém uma janela próxima à posição de reprodução ou busca. O servidor interrompe a sessão se o espaço livre atingir a reserva de 256 MiB.

A seleção automática considera os limites técnicos e tenta fontes com pelo menos 20 seeders em ordem decrescente. O idioma preferido desempata contagens iguais. Se a preparação expirar ou a decodificação falhar antes de começar, podem ser tentadas até duas alternativas elegíveis. Uma versão escolhida manualmente permanece selecionada.

Para fontes do catálogo remoto sem trackers, o servidor acrescenta uma lista fixa de trackers UDP públicos validados. O anúncio compartilha o IP do cliente e o identificador do torrent com esses serviços. Defina `WEB_PUBLIC_TRACKERS=off` para desativar esse complemento. Magnets manuais e fontes que já informam trackers não recebem a lista. A lista foi selecionada a partir de [trackerslist](https://ngosang.github.io/trackerslist/).

O serviço web seleciona os endereços de saída IPv4 e IPv6 disponíveis para os sockets do motor. Quando nenhuma rota é detectada, o motor mantém a configuração padrão. A API de sessão informa contagens agregadas de descoberta e transferência quando disponíveis. O progresso exibido na preparação considera somente o prefixo verificado.

## Acesso pela rede local ou Tailscale

Para permitir acesso a partir de outro dispositivo, selecione o endereço da interface desejada. Os exemplos abaixo usam os endereços deste servidor. Substitua-os caso a rede mude.

```bash
# LAN
WEB_HOST=192.168.1.189 WEB_PORT=8787 ./gradlew :web-server:run

# Tailscale
WEB_HOST=100.80.167.47 WEB_PORT=8787 ./gradlew :web-server:run
```

Abra `http://192.168.1.189:8787` ou `http://100.80.167.47:8787` no dispositivo correspondente. Se necessário, confira os endereços com `ip -brief addr` ou `tailscale ip -4`. Para escutar em todas as interfaces IPv4, use `WEB_HOST=0.0.0.0`. O firewall precisa permitir a porta escolhida na rede de confiança.

Sem `WEB_HOST`, o servidor escuta em `0.0.0.0`, na porta `8787`. O servidor HTTP local não oferece autenticação ou TLS. Restrinja o acesso a dispositivos confiáveis e evite encaminhar a porta diretamente à internet. Para acesso apenas no próprio computador, mantenha `WEB_HOST=127.0.0.1`.

O servidor aceita os IPs das interfaces locais e `localhost` no cabeçalho Host. Para usar um nome DNS adicional, configure `WEB_ALLOWED_HOSTS` com os nomes separados por vírgula. Os endereços HTTPS dos provedores podem ser ajustados com `WEB_CATALOG_URL` e `WEB_STREAMS_URL`.

## Testes locais sem serviços externos

Os testes preparam um catálogo fictício, um vídeo sintético existente no projeto e um torrent local sem trackers. Eles iniciam o servidor em loopback, exercitam a API e a reprodução por intervalos HTTP, incluindo o motor torrent nativo, e encerram o processo ao terminar.

```bash
python3 -m unittest discover -s web/tests -v
```

Para testar uma distribuição já gerada com `:web-server:installDist`, execute `WEB_TEST_DIST=1 python3 -m unittest discover -s web/tests -v`.

Para abrir a mesma fixture manualmente, prepare um diretório novo.

```bash
python3 web/tests/prepare_fixture.py /tmp/popcorn-web-fixture
WEB_HOST=127.0.0.1 WEB_PORT=8787 \
  WEB_FIXTURES=/tmp/popcorn-web-fixture/catalog.json \
  WEB_DATA_DIR=/tmp/popcorn-web-fixture/data \
  ./gradlew :web-server:run
```

A variável `WEB_DATA_DIR` define o diretório de dados de trabalho do servidor. A porta `0` solicita uma porta livre ao sistema. Consulte a saída do servidor para obter a porta efetiva.

O catálogo e as fontes usam os provedores configurados em `WEB_CATALOG_URL` e `WEB_STREAMS_URL`. Os endereços devem usar HTTPS. Para aceitar um nome de host adicional, informe-o em `WEB_ALLOWED_HOSTS`, separado por vírgulas. A lista padrão inclui os endereços de rede da máquina.

Os arquivos da interface são incluídos na distribuição durante a compilação. Durante o desenvolvimento, `WEB_ROOT` pode apontar para `web/client` para carregar alterações locais sem recompilar.

## Distribuição e serviço local

Em Linux, a distribuição inclui o servidor e os arquivos do navegador. O script mantém o processo em segundo plano e grava o log em `$XDG_STATE_HOME/popcorntime-web` ou `~/.local/state/popcorntime-web`.

```bash
./gradlew :web-server:installDist
./scripts/web-service.sh start
./scripts/web-service.sh status
./scripts/web-service.sh stop
```

O script escuta em `0.0.0.0:8787` por padrão. Para limitar o acesso, defina `WEB_HOST` antes de iniciar. `WEB_PORT` e `WEB_DATA_DIR` também podem ser definidos no ambiente.

Com Firefox e geckodriver instalados, o teste de navegador inicia uma instância isolada com mídia sintética.

```bash
./scripts/web-browser-smoke.py
```

O teste opcional de navegação exige Firefox e geckodriver. Depois de gerar a distribuição, execute `python3 scripts/web-browser-smoke.py`. Ele abre o catálogo, seleciona uma fonte sintética e verifica se o navegador carrega o vídeo.

Para testar a transferência entre um tracker e um peer locais, a API real e a reprodução no navegador, execute os comandos abaixo. A fixture usa um vídeo sintético e não altera as regras de rede do servidor de produção.

```bash
./gradlew :web-server:torrentBrowserFixtureClasspath
python3 scripts/web-torrent-browser-e2e.py
```

O teste exige resposta HTTP 206, primeiro quadro e avanço do relógio do vídeo. Para testar a seleção automática em 360p com Ray Gunn, gere também `:web-server:installDist` e execute `python3 scripts/web-torrent-browser-e2e.py --ray-gunn --automatic`. Para testar uma fonte específica, use `--ray-gunn --source-index 1`. O índice `2` seleciona a segunda fonte disponível. O teste público pode falhar se a fonte ou a rede não fornecer dados verificáveis. Nenhum quadro do filme é salvo.

Em Linux, também é possível testar a transferência e reprodução sintéticas com WebKitGTK 4.1. O teste requer GTK 3, PyGObject, GStreamer com VP8 e um servidor gráfico.

```bash
./gradlew :web-server:torrentBrowserFixtureClasspath
xvfb-run -a /usr/bin/python3 scripts/web-torrent-webkit-smoke.py
```

O teste WebKitGTK usa uma janela estreita e um agente de usuário de iPhone. A validação em Safari no dispositivo físico continua necessária.

## Áudio preferido e reprodução automática

Nos detalhes de cada título, **Áudio preferido** permite seguir o navegador ou salvar um idioma neste navegador. Em **Automática**, o app procura a maior resolução viável para o aparelho e a conexão. Nessa resolução, prioriza o áudio preferido anunciado e escolhe a versão com mais seeders. Sem áudio preferido disponível, escolhe a versão mais disponível na mesma resolução. Ao descer de resolução, procura novamente o idioma preferido. Fontes com menos de 20 seeders ou contagem desconhecida ficam disponíveis para escolha explícita.

Até três fontes elegíveis podem ser tentadas durante a preparação. Uma resolução manual fixa as tentativas naquela resolução. A escolha explícita de versão mantém apenas aquela fonte. Quando a resolução escolhida manualmente supera um limite conhecido, o seletor mostra um triângulo amarelo que abre a explicação ao ser pressionado. A ausência de medição de rede, por si só, não gera o aviso.

O player tenta iniciar com som e pode iniciar mudo se a política do navegador bloquear áudio. Os controles nativos permitem ativar o som. Um bloqueio total pode exigir uma interação nativa do usuário. Informações de idioma fornecidas apenas por bandeiras são indicadas como possíveis.

Os testes e as limitações estão em [docs/web-autoplay-ranking](../docs/web-autoplay-ranking/README.md).
