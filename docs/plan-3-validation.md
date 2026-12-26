# Validação do Plano 3

A implementação integrada está na branch `feature/plan-3-streaming`, com base em `c72d5c46`. A revisão funcional avaliada é `0393e110`. Os commits posteriores de documentação não alteram o aplicativo.

## Trabalho paralelo

Os agentes trabalharam em áreas independentes, com testes próprios e integração por commits. Os agentes Luna 6 verificaram e corrigiram busca e idiomas em `3ec7db0d`, dispensas do Watch Next em `9c3c78fc` e identidades na sincronização em `77a26f41`. A validação integrada também incluiu as correções do ciclo de superfície, transporte e recriação do player.

## Reprodução dos testes

Execute as suítes JVM, a compilação Android e o lint com JDK 17 e o SDK do projeto.

```bash
./gradlew :stream-server:testDebugUnitTest :base:testDebugUnitTest \
  :stream-torrent:testDebugUnitTest :shared:desktopTest :torrent-engine:test :desktop:test
./gradlew :base:assembleDebugAndroidTest :mobile:assembleDebug :mobile:assembleDebugAndroidTest \
  :tv:assembleDebug :tv:assembleDebugAndroidTest :mobile:lintDebug :tv:lintDebug
./gradlew -PtvAbi=armeabi-v7a :mobile:assembleOptimized :tv:assembleOptimized
```

Reserve um servidor ADB e dois emuladores distintos. Os scripts conferem os seriais e recusam o servidor ADB padrão.

```bash
export ADB_PORT=5039 MOBILE_SERIAL=emulator-5560 TV_SERIAL=emulator-5562
scripts/test-plan-3-emulators.sh
scripts/test-plan-3-pairing.sh --library-acceptance
```

O teste de pareamento encaminha uma conexão local entre os emuladores e remove os encaminhamentos ao terminar. O cenário opcional usa um perfil sintético temporário. Execute-o em dispositivos de teste sem reprodução ativa.

## Resultados

| Ambiente | Resultado |
| --- | --- |
| JVM | `stream-server` 1, `base` 48, `stream-torrent` 11, `shared` 50 e `torrent-engine` 1 testes passaram. `desktop` executou 9, com 2 ignorados por ausência de VLC no ambiente padrão. |
| Android móvel API 35 x86_64 | 6 testes de `base` e 22 de `mobile` passaram, incluindo PiP, recriação, reprodução local e torrent sintético. |
| Android TV API 36 x86_64 | 8 testes passaram, incluindo publicação, dispensa e troca de perfil no provedor Watch Next. |
| Android API 21 x86_64 | 5 testes de `base` e 9 de `mobile` passaram. |
| Pareamento entre emuladores | Os dois lados passaram na troca TLS e no cenário de biblioteca com sincronização, exclusão e revogação. |
| Build | Lint de celular e TV, APKs de depuração e APKs otimizados passaram. O APK otimizado da TV foi compilado para `armeabi-v7a`. |

O teste padrão de desktop ignora os casos que exigem VLC quando a biblioteca não está instalada. A revisão anterior `f0442b96` também foi testada no Linux com VLC e Xvfb, com 9 testes aprovados. O código de desktop permaneceu inalterado desde então.

## Atualização e medições

O harness de benchmark permite instalar a versão de referência, preparar a mídia sintética e semear dados antigos. Em seguida, a instalação com `adb install -r -t` preserva os dados para a verificação de migração. Use um emulador descartável e os cenários `upgrade-seed` e `plan3-upgrade-verify` descritos em [benchmarks](../benchmarks/README.md).

As medições locais usam `mobile/src/androidTest/assets/synthetic-playback.mp4`, uma fixture sintética de 15 segundos. O procedimento e os limites das métricas estão em [benchmarks](../benchmarks/README.md). O primeiro desenho da atividade de entrada não garante que o catálogo remoto esteja carregado.

A atualização de `c72d5c46` para `0393e110` foi testada no emulador móvel API 35. Preferências, posição, histórico, fila e checksum do arquivo foram preservados. A migração SQLite e a faixa de retomada foram confirmadas novamente após encerrar o processo.

Na repetição com três inícios e 60 ações de controle, os resultados abaixo foram coletados no mesmo emulador com os APKs otimizados.

| Métrica | Referência | Plano 3 |
| --- | ---: | ---: |
| Primeiro desenho da atividade inicial, p95 | 1.101 ms | 1.062 ms |
| Primeiro quadro após aquecimento, p95 | 2.257 ms | 2.372 ms |
| Resposta visual aos controles, p95 | 228 ms | 222 ms |
| Confirmação dos controles, p95 | 197 ms | 183 ms |
| PSS mediana | 78.598 KiB | 81.139 KiB |

O primeiro início da rodada inicial chegou a 24,7 s na referência e 26,6 s na candidata. A repetição com cinco inícios aquecidos ficou em cerca de 2,3 s no p95 em ambos os APKs. O desenho inicial teve 19 medidas válidas de 20 em cada versão. Os contadores de vídeo registraram perdas durante a inicialização. A amostra curta em emulador serve para detectar problemas e ainda requer confirmação em hardware.

## Limitações de plataforma

A confirmação visual do cartão Watch Next no launcher, a saída para um display externo e a jornada completa de transferência de reprodução em rede local ainda exigem aparelhos compatíveis. O encaminhamento ADB do teste TLS não valida descoberta NSD em uma LAN real. A validação física na Mi Box, a medição de desempenho nesse aparelho e a execução no Windows permanecem pendentes.
