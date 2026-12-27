# Diagnóstico de negociação de metadados

O probe reproduz a configuração de pré-metadados usada na investigação documentada em [handshake-probe.txt](../../docs/web-torrent-recovery/evidence/handshake-probe.txt). Ele consulta o catálogo remoto para selecionar até duas fontes 360p distintas e observa sessões libtorrent isoladas por até 15 segundos cada, em paralelo. A seleção do catálogo e a disponibilidade das fontes podem mudar.

## Compilação offline

É necessário um JDK 17 ou superior e uma distribuição web instalada da mesma versão do código. A distribuição padrão fica em `web/server/build/install/popcorntime-web`. Para gerar uma distribuição em uma área de trabalho separada, use `./gradlew :web-server:installDist`. O script compila em um diretório temporário e remove esse diretório ao sair.

```bash
scripts/diagnostics/probe-metadata.sh --compile-only
```

Para usar outra distribuição, defina `POPCORN_WEB_DISTRIBUTION` com o caminho da pasta que contém `lib/`. O modo padrão também é `--compile-only` e não consulta a rede.

## Execução opcional

```bash
scripts/diagnostics/probe-metadata.sh --run
```

A execução consulta serviços externos e participa da descoberta de pares. Anúncios de trackers e DHT podem expor o endereço IP do cliente e a identidade do torrent aos participantes da rede. Use somente onde essa comunicação esteja autorizada. O probe imprime contagens agregadas e códigos numéricos de erro. Ele não imprime hashes, endereços de pares, identificadores das fontes nem nomes de arquivos de mídia. A preparação usa diretórios temporários, removidos ao encerrar as sessões. O script mantém a saída de erro da JVM em seu diretório temporário para evitar exposição acidental de endpoints.

Os máximos de pares, sementes, extensões e handshakes são amostras independentes a cada segundo. A flag de extensão indica suporte genérico e não comprova suporte a `ut_metadata`. Os contadores nativos de sessão representam mensagens enviadas e recebidas. Erros de pares podem aparecer em mais de um tipo de alerta. Uma janela curta não determina a causa de falhas de negociação nem a disponibilidade global de sementes.
