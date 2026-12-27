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

Na reprodução por torrent, o player aguarda um prefixo de peças verificadas antes de conectar o vídeo. A reserva inicial mira 2 MiB e usa no máximo oito peças. O motor também prioriza as peças finais para leitura de índices MP4 e mantém uma janela próxima à posição de reprodução ou busca. O indicador no player acompanha o pré-carregamento. O servidor interrompe a sessão se o espaço livre atingir a reserva de 256 MiB.

A seleção automática considera o formato, os codecs indicados no nome e a capacidade informada pelo navegador. Se uma fonte falhar ao decodificar antes de começar, o player pode tentar até duas alternativas da mesma resolução. Uma versão escolhida manualmente permanece selecionada.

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
