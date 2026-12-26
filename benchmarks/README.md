# Medições do Plano 1

Os testes usam um seeder privado e arquivos autorizados. Os arquivos de mídia, APKs e relatórios brutos ficam fora do Git. Os manifestos da linha de base e da candidata registram os checksums dos APKs locais.

## Preparação

É necessário ter JDK 17, Android SDK, `adb`, FFmpeg com `libx264` e `libx265`, Python 3 e o módulo Python `libtorrent` 2.0.11. Use um ambiente virtual para instalar o módulo.

```bash
python3 -m venv .venv-plan1
.venv-plan1/bin/pip install libtorrent==2.0.11
FFMPEG=ffmpeg benchmarks/generate-fixtures.sh benchmarks/fixtures smoke
FFMPEG=ffmpeg benchmarks/generate-fixtures.sh benchmarks/fixtures matrix
.venv-plan1/bin/python benchmarks/seed.py benchmarks/fixtures/plan1-h264.mp4
```

O perfil `smoke` gera H.264/AAC. `matrix` gera H.264/AAC e HEVC de 10 bits em MKV com duas faixas de áudio e legendas. Os perfis `long` e `4k` também estão disponíveis. O vídeo sintético de duas horas repete um trecho curto. Para avaliar bitrate variável, HDR ou áudio multicanal, forneça arquivos autorizados representativos. O teste desses formatos depende da capacidade de verificar a saída.

O perfil `long-h264` gera uma opção 1080p de menor tamanho para volumes de teste limitados. Ele inclui dez segundos adicionais para permitir a inicialização antes da medição. O perfil `long-mkv` gera H.264 com bitrate variável, duas faixas de áudio e legendas. Use `--variant-rate` no seeder para limitar cada variante separadamente durante uma sessão concorrente em vários emuladores.

O seeder escuta apenas em `127.0.0.1`. O endereço padrão `10.0.2.2` permite que o emulador alcance a porta de pares do servidor. O `adb reverse` encaminha a porta HTTP do tracker. Cada início em transferência ativa recebe um nome e hash próprios para evitar reutilizar um arquivo completo. Após 100 variantes, reinicie o seeder. Para vários pares, `--peers N` cria sessões locais. A política do cliente pode limitar conexões a um único par por endereço IP. Uma medição realista de limites de conexão exige pares em endereços distintos.

## Builds

```bash
./gradlew :base:testDebugUnitTest :stream-torrent:testDebugUnitTest :shared:allTests
./gradlew :mobile:assembleOptimized :tv:assembleOptimized -PtvAbi=x86_64
./gradlew :tv:assembleOptimized -PtvAbi=armeabi-v7a
./gradlew :benchmark-harness:assembleDebug -PbenchmarkTarget=mobile -PbenchmarkPackage=org.popcorntime.android.modern
./gradlew :benchmark-harness:assembleDebug -PbenchmarkTarget=tv -PbenchmarkPackage=org.popcorntime.android.modern.tv.dev
```

Os APKs `optimized` usam assinatura de depuração para instalação de teste e têm `debuggable=false`. Os builds `release` devem receber a assinatura de distribuição apropriada. Os IDs das variantes de teste coincidem com os APKs de referência usados aqui. A instalação com `-r` preserva os dados se a assinatura for compatível.

`-PenableR8=false` gera a variante otimizada sem R8 para comparação. Para medir R8 sem misturar outras mudanças, compare essa variante com a gerada usando o valor padrão. Os perfis ART publicados em `src/optimized` também são incluídos nos builds `release`.

## Reprodução e controles

Selecione sempre um serial explicitamente. O script recusa dispositivos físicos sem `--allow-physical`.

Em um emulador móvel recém-iniciado, abra o player uma vez e confirme o aviso
de tela cheia do Android. O aviso do sistema pode manter o foco e impedir a
automação de tocar nos controles. Confira que `adb -s SERIAL shell settings get
secure immersive_mode_confirmations` retorna `confirmed` antes da matriz.

```bash
python3 benchmarks/run.py --serial emulator-5558 --target tv \
  --apk benchmarks/candidate/tv-x86_64.apk --harness benchmarks/candidate/harness-tv.apk \
  --engine vlc --scenario local --samples 3 --stable-samples 3 \
  --actions 12 --no-cold --output benchmarks/results/tv-vlc-local
```

Por padrão são 20 inícios por cenário e 60 ações no primeiro início. Cada execução limpa somente a posição do arquivo de teste. A primeira ação de TV usa o botão central com a interface oculta. As outras ações usam eventos de transporte. Os eventos monotônicos do app medem o intervalo desde a injeção do comando Android até o início do desenho do estado e, separadamente, até a confirmação do motor. O evento de desenho ocorre antes da apresentação efetiva na tela. Em versões antigas sem esses eventos, a latência visual da TV pode ficar indisponível.

O runner limita o tempo de cada chamada de instrumentação conforme a duração solicitada. A transferência do arquivo de teste tem limite de uma hora. Uma conexão ADB interrompida encerra a execução em vez de aguardar indefinidamente.

Nos três primeiros inícios, a perda de vídeo é calculada a partir das diferenças dos contadores de imagens exibidas e perdidas informados pelo motor, após 3 s de aquecimento e durante 5 s. Use `--stable-samples` para ampliar essa coleta. Os contadores não medem diretamente a apresentação física da imagem. `videoMetricSamples` informa quantas janelas produziram uma medida válida.

`videoLostFrames` soma as perdas informadas em todas as janelas válidas e `videoLossMaxPercent` registra a pior janela. `videoTotalLostFrames` soma os contadores acumulados dos inícios, incluindo o período anterior à janela estável. A verificação exige ao menos três janelas válidas sem perdas e contadores acumulados disponíveis em todas as execuções. A mediana isolada pode ocultar perdas. Os contadores do VLC também podem omitir quadros descartados antes de chegar à saída, por isso a apresentação e a sincronização precisam de verificação adicional.

Cada amostra inclui `frameCounters` no primeiro quadro detectado, após os comandos, no início da janela estável e no fim. Os registros trazem a posição, os contadores disponíveis e o instante monotônico da observação. O primeiro registro pode ocorrer até um intervalo de sondagem após a apresentação do quadro.

Os quadros lentos da interface são coletados durante as ações de controle pelo [FrameMetrics do Android](https://developer.android.com/reference/android/view/FrameMetrics). O Android pode descartar relatórios de tempo quando o listener não acompanha a produção. O relatório separa esses descartes e medidas indisponíveis em `uiMetricReportsDropped` e `uiMetricReportsUnavailable`. `uiMetricReportCoveragePercent` expressa a cobertura dos relatórios recebidos e descartados. Um valor baixo impede concluir que a meta da interface foi atingida. Os limites da janela são aproximados devido à entrega assíncrona dos callbacks. Esses descartes de relatórios não contam como quadros perdidos pelo VLC.

O relatório registra o motor efetivamente usado em cada início. A aplicação usa a integração direta do LibVLC do Plano 0. Os testes da integração experimental estão preservados em `feature/vlc-addition`.

Os cenários são arquivo local, torrent completo após aquecimento e torrent ativo com taxa limitada. `--scenario` seleciona um deles. `--recovery --scenario active --actions 0` interrompe o seeder, busca uma região distante, pausa, restaura os dados e verifica a retomada. `--cpu` coleta `top` em uma passada separada. CPU é expressa em porcentagem de um núcleo e inclui os processos de codec identificáveis. Os valores ausentes permanecem nulos. A coleta de CPU e memória pode afetar as medições de quadros.

Use `--retry-wait --scenario active --actions 0` para acionar a opção de nova tentativa durante uma espera e verificar a posição retomada. Os testes conferem a interrupção real do seeder e reprovam quando os eventos esperados não ocorrem.

Use `--network-resume --scenario active --actions 0` para interromper o seeder até a reprodução parar, aguardar mais 35 segundos e restaurar a rede. O teste verifica a retomada automática sem comandos de reprodução.

Use `--memory-reopen --scenario active --samples 1 --actions 0` para abrir e fechar o player duas vezes no mesmo processo. As amostras registram PSS, memória nativa e identificação do processo durante a reprodução e após o fechamento. O cenário local também é aceito.

Use `--service-rebind --scenario active --samples 1 --actions 0` para verificar a conexão tardia do serviço de torrent e o avanço da reprodução após reconectar.

O seeder usa TCP para evitar perdas de uTP no emulador e aplica o limite de taxa também às conexões locais. O teste ativo verifica os bytes disponíveis no início e falha quando não consegue confirmar que a transferência ainda estava incompleta.

Quando os cenários forem executados separadamente, combine relatórios compatíveis com `python3 benchmarks/merge-reports.py --output benchmarks/results/combinado.json RELATORIO1 RELATORIO2`. O comando verifica o APK, o arquivo, o motor e o dispositivo.

O arquivo local é preparado por uma conexão temporária em loopback via `adb reverse`. Para apenas instalar e preparar o arquivo, use `--stage-only --output benchmarks/results/stage`. Isso também funciona no Android 5. A preparação altera as preferências de teste do app, portanto use um emulador dedicado.

Use `--focus --scenario local` para verificar a perda transitória e a recuperação do foco de áudio. O resultado aparece no campo `focus` da amostra. Atualize o manifesto dos APKs locais com `python3 benchmarks/write-manifest.py --aapt /caminho/para/aapt` depois de recompilar.

Use `--recreate --scenario local` para recriar a tela do player durante uma pausa e verificar a posição e a retomada. O resultado aparece no campo `recreation`.

Para comparar limites de conexão, execute a mesma matriz com `--connections 200` e `--connections 50`, usando um seeder com múltiplos pares alcançáveis em endereços distintos. O seeder aceita listas de endereços IPv4 em `--listen-hosts` e `--peer-host` com `--peers N`. Para vincular endereços privados fora do loopback, é necessário usar `--allow-lan`. Faça isso apenas em uma rede de teste autorizada. Os endereços precisam existir e ser alcançáveis pelo dispositivo. O relatório registra a taxa média de envio e pode coletar CPU com `--cpu`. Várias portas no mesmo endereço podem ser limitadas a um único par pelo cliente.

O harness também oferece os cenários `upgrade-seed` e `upgrade-verify`. Em um emulador dedicado, instale a linha de base, prepare o arquivo com `--stage-only` e execute `upgrade-seed`. Instale a candidata com `adb -s SERIAL install -r -t` e execute `upgrade-verify`. O resultado verifica preferências, posição, histórico recente, registro da fila e o checksum do arquivo. O cenário `initial-wait` recebe `-e source URL` de uma variante inédita do torrent e testa o aviso e a nova tentativa antes do player. O seeder precisa estar acessível pelo encaminhamento da porta 49300.

Para verificar também a migração do Plano 3, execute `plan3-upgrade-verify` depois de instalar a candidata. Esse cenário abre a biblioteca pelo aplicativo e consulta o banco em modo somente leitura. Os campos `activityResumed`, `libraryMigrationCompleted`, `positionPreserved` e `continueWatchingPreserved` devem ser verdadeiros. Repita após `am force-stop` para verificar a persistência.

```bash
adb -s "$SERIAL" shell am instrument -w -e scenario upgrade-seed \
  org.popcorntime.benchmark.mobile/org.popcorntime.benchmark.BenchmarkInstrumentation
adb -s "$SERIAL" install -r -t "$CANDIDATE_APK"
adb -s "$SERIAL" shell am instrument -w -e scenario plan3-upgrade-verify \
  org.popcorntime.benchmark.mobile/org.popcorntime.benchmark.BenchmarkInstrumentation
```

Para a sessão longa, gere o perfil `long-mkv` ou forneça um arquivo autorizado com duas horas e execute `--long --scenario active --fixture caminho/plan1-arquivo.mkv` com o seeder servindo o mesmo arquivo. Use `--scenario local` para reprodução local. O script coleta PSS a cada cinco minutos e compara as medianas dos primeiros e últimos 20 minutos após o aquecimento. Revise também os logs de crash e ANR e confirme a liberação da memória ao fechar o player. Uma sessão interrompida invalida o aceite. Cenários exclusivos de torrent dispensam a cópia local adicional do arquivo.

## Macrobenchmarks e perfis

O módulo `:macrobenchmark` usa `StartupTimingMetric` e `FrameTimingMetric`. `coldStartup` usa compilação sem perfil e `coldStartupWithBaseline` exige o perfil instalado. Ambos executam 20 lançamentos frios. Instale o APK alvo e o APK de teste gerado em `benchmarks/macro/build/outputs/apk/benchmark` e execute os testes com o runner AndroidJUnitRunner. Emuladores exigem a opção de supressão `EMULATOR` e servem para verificar o procedimento.

Para medir a jornada do catálogo, compile com `-PprofileJourney=true` e execute `catalogFrames`. Para recolher perfis, execute `Plan1BaselineProfile#startup` e `Plan1BaselineProfile#catalogDetailPlayer` com o APK de jornada correspondente. Prepare antes o arquivo `plan1-h264.mp4` pelo cenário `stage` do harness. O runner informa o caminho dos perfis no dispositivo. Copie os arquivos com `adb -s SERIAL pull` e combine-os com `merge-profiles.py`.

O perfil de inicialização vai para `src/optimized/startup-prof.txt`. O perfil combinado vai para `src/optimized/baseline-prof.txt` de cada aplicativo. O script de comparação sempre exige revisão em hardware físico antes de promover um motor.
