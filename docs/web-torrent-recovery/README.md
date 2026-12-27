# Reprodução de torrents na web

## O que foi verificado

O fluxo de reprodução abre a preparação antes de montar o player. A tela mostra a etapa atual, permite cancelar e preserva a resolução e a versão escolhidas. O vídeo é conectado depois que o motor confirma o prefixo de peças verificadas. O servidor aceita o cancelamento mesmo antes da resposta de criação da sessão.

Nos ensaios iniciais de Ray Gunn em 360p, as duas fontes retornadas pelo provedor continham apenas o identificador do torrent, sem trackers. Uma tentativa chegou aos metadados e expirou na reserva inicial, com progresso verificado de 0%. A outra expirou na busca dos metadados. O DHT encontrou nós e conexões temporárias, o que não comprova disponibilidade dos dados.

O host de teste tinha 61 interfaces de rede, muitas delas virtuais. Ao complementar as fontes com trackers UDP, os ensaios registraram centenas de alertas de erro de tracker. Com a seleção das interfaces roteadas, as duas tentativas finais registraram seis erros cada. A causa de cada falha pública não pode ser inferida apenas pela contagem de peers.

Na rodada final, as duas fontes de Ray Gunn em 360p encerraram com `metadata_timeout` após cerca de 81 e 83 segundos. O DHT encontrou nós e houve conexões temporárias, mas as amostras registraram zero sementes conectadas e zero bytes de payload. O primeiro quadro do filme não foi confirmado. Os registros de cada tentativa estão em [fonte 1](evidence/ray-gunn-360p-1.txt) e [fonte 2](evidence/ray-gunn-360p-2.txt).

O [probe de negociação](../../scripts/diagnostics/README.md) confirmou duas identidades distintas no mesmo catálogo e registrou apenas conexões transitórias nas janelas observadas. O [relatório de negociação](evidence/handshake-probe.txt) descreve os contadores e seus limites. A [comparação de flags](evidence/flag-probe.txt) não justificou mudar a configuração de preparação.

O [plano de recuperação](plano-astra.md) foi elaborado a partir dos diagnósticos e das capturas anteriores à implementação. Os resultados finais estão registrados acima e nos arquivos de evidência.

## Testes reproduzíveis

```bash
./gradlew :web-server:installDist :web-server:torrentBrowserFixtureClasspath :web-server:test :torrent-engine:test
WEB_TEST_DIST=1 python3 -m unittest discover -s web/tests -v
node --test web/tests/*.test.cjs
python3 scripts/web-browser-smoke.py
python3 scripts/web-torrent-browser-e2e.py --screenshots /tmp/popcorn-e2e-capturas
python3 scripts/web-torrent-browser-e2e.py --ray-gunn --source-index 1
python3 scripts/web-torrent-browser-e2e.py --ray-gunn --source-index 2
```

O teste sintético inicia um tracker e um peer em loopback, com o diretório de downloads vazio. Ele usa a API e o motor reais, confirma HTTP 206 e exige primeiro quadro e avanço do relógio do vídeo. O teste público seleciona uma fonte real de 360p por vez, limita o armazenamento temporário e encerra a sessão ao terminar. As capturas são permitidas somente no teste sintético.

As capturas de preparação e reprodução sintética e os logs dos ensaios estão em [evidence](evidence/). O teste Firefox inclui uma janela estreita. O ensaio WebKitGTK usa vídeo VP8 sintético e agente de usuário de iPhone. A validação em iPhone físico continua necessária para confirmar o comportamento no Safari desse dispositivo.
