# Autoplay e seleção de torrents na web

O [plano do Astra](plano-astra.md) orientou a implementação. A preferência de áudio fica no navegador, em **Áudio preferido** nos detalhes de cada título. **Seguir navegador** usa o idioma do dispositivo. A resolução e a versão escolhidas manualmente continuam sendo respeitadas.

## Como a seleção funciona

A seleção automática considera a compatibilidade do navegador, a disponibilidade anunciada e a resolução. A partir de 720p, a ordem de idiomas é o preferido, inglês e o idioma original quando declarado pelo catálogo. Depois entram as demais resoluções seguindo a mesma ordem. Fontes sem informação de áudio e outras línguas permanecem disponíveis como alternativas.

Metadados de áudio declarados têm prioridade. Uma linha isolada de bandeiras fornece apenas um possível idioma, identificado assim na lista de versões. O catálogo pode omitir o idioma original ou anunciar dados imprecisos. Nesses casos, a seleção usa os sinais disponíveis e mantém as alternativas. Uma fonte escolhida manualmente não é trocada automaticamente.

O servidor envia uma ordem estável para desempatar fontes equivalentes e limita a lista a 1.024 identidades distintas. A ordenação final usa as capacidades do navegador. A existência de sementes anunciadas não garante que o torrent entregue dados.

Em **Automática**, falhas de preparação ou formato elegíveis permitem tentar até três fontes na ordem da seleção, inclusive em outra resolução. Uma resolução escolhida manualmente permanece fixa. Essa ampliação do [plano](plano-astra.md) reduz a necessidade de voltar às opções quando a primeira resolução falha.

## Reprodução

Ao preparar o vídeo, a aplicação tenta iniciar com som. Se o navegador bloquear essa tentativa, ela tenta uma vez com o vídeo mudo, no mesmo player e sem um botão sobreposto. Os controles nativos permitem ativar o som. Se o navegador bloquear também o vídeo mudo, a aplicação informa a restrição e mantém os controles nativos disponíveis. Uma pausa do usuário não dispara novas tentativas automáticas.

## Verificação

```bash
./gradlew :web-server:installDist :web-server:torrentBrowserFixtureClasspath :shared:desktopTest :web-server:test :torrent-engine:test
WEB_TEST_DIST=1 python3 -m unittest discover -s web/tests -v
node --test web/tests/*.test.cjs
python3 scripts/web-browser-smoke.py
python3 scripts/web-language-ranking-e2e.py
python3 scripts/web-torrent-browser-e2e.py
xvfb-run -a /usr/bin/python3 scripts/web-torrent-webkit-smoke.py --simulate-blocked-audio
```

O E2E de idiomas usa catálogo e vídeo locais sintéticos. Ele verifica preferência persistida, fallback para inglês, idioma original e outra resolução, além de início mudo sem clique adicional. As capturas opcionais são geradas com `python3 scripts/web-language-ranking-e2e.py --screenshots /tmp/popcorn-ranking-capturas`.

O ensaio WebKitGTK usa vídeo sintético VP8 e simula o bloqueio de áudio. Ele não substitui a validação em Safari de um iPhone físico.

## Resultados

Os testes locais passaram em Firefox e WebKitGTK, incluindo a transferência de um torrent sintético e o avanço do vídeo. As capturas e os registros estão em [evidence](evidence/). O teste público de Ray Gunn em 360p encontrou duas fontes, mas a seleção automática não chegou a reproduzir. A última tentativa terminou em `metadata_timeout`. Uma tentativa manual anterior chegou ao buffering e terminou em `buffer_timeout`, com zero bytes de vídeo recebidos. A reprodução real de Ray Gunn continua sem confirmação neste ambiente.

Para repetir o teste público, execute `python3 scripts/web-torrent-browser-e2e.py --ray-gunn --automatic`. O resultado depende da disponibilidade dos peers e da rede. Uma fonte com vários áudios pode iniciar na faixa escolhida pelo navegador. A seleção de fonte usa os idiomas anunciados e não confirma a faixa ativa.
