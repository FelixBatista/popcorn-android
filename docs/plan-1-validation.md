# Validação do Plano 1

## Estado atual

A integração direta do Plano 0 foi restaurada nesta branch. Ela já utilizava LibVLC. A implementação experimental e seus resultados foram preservados em `feature/vlc-addition`.

- Passaram os testes unitários de `base`, `stream-torrent` e `shared`, a compilação Kotlin móvel e TV e os 18 testes Python.
- Passaram os builds otimizados móvel, TV x86_64 e TV ARMv7, além dos dois APKs do harness. Os hashes estão em `benchmarks/candidate/manifest.json`.
- Um teste curto na TV emulada x86_64 abriu um vídeo local sintético em 2.087 ms. A posição avançou de 427 ms a 6.400 ms. Houve 12 quadros perdidos acumulados antes da janela estável e zero durante os 49 quadros dessa janela. O log não registrou `pcm_writei failed`.
- O teste não valida controles, torrent ativo, sincronismo de áudio ou desempenho na Mi Box física. A barra secundária do player anterior estima a posição a partir dos bytes disponíveis.
- O relatório está em `benchmarks/results/plan1-restored-tv-smoke/report.json`.

Os resultados históricos abaixo pertencem às revisões anteriores e não validam a restauração.

## Histórico da integração experimental

O VLC permanece como motor padrão. A revisão atual desativa o descarte configurado de quadros B, agrupa transições breves de buffer, prepara o cache de fontes em segundo plano e separa os tempos de entrada no runner. Os testes unitários do app e os 18 testes Python passaram. Os builds otimizados e release para móvel, TV x86_64 e TV ARMv7 foram concluídos.

Na sessão curta do emulador móvel headless, as três janelas informaram zero perdas em 354 quadros. O pior início levou 29 s e o p95 visual foi de 287 ms. O HAL registrou 340 falhas de escrita de áudio. Na sessão com emulador gráfico e PulseAudio carregado, um início excedeu o limite de 30 s, outro levou 25 s e o terceiro 2,3 s. Duas janelas válidas informaram cinco perdas em 241 quadros e houve 186 falhas no HAL. O aceite de vídeo, início e áudio permanece pendente.

Após adicionar o preparo do cache de fontes, a criação em um processo de interface levou 21,0 s. Um segundo processo validou o cache em 40 ms. A sessão sem logs detalhados abriu os dois primeiros vídeos em 2,55 s e 2,67 s. Cada janela informou uma perda em 125 e 118 quadros exibidos. O ADB desconectou durante o terceiro início. O p95 visual das 12 ações concluídas foi de 325 ms. O teste registrou 274 falhas no HAL até a desconexão. A sessão não atende aos critérios de vídeo, controles e áudio.

No teste curto de TV x86_64, um vídeo local abriu em 2,55 s, com 1.742 ms após os dados. A janela de 3 s informou 71 quadros exibidos e uma perda. O contador acumulado ao fim da coleta registrou 44 perdas na TV e 57 e 46 nas duas aberturas móveis. Esses contadores incluem o período anterior à janela estável. Não houve falha `pcm_writei` no trecho de log da TV. Os dois comandos da TV levaram 26 a 29 ms entre o recebimento no app e o início do desenho. O pior percurso completo levou 689 ms, incluindo 561 ms de injeção. A amostra de TV é pequena e não valida desempenho ou sincronização em hardware físico.

Um segundo teste curto de TV coletou os contadores em cada fase. No primeiro quadro detectado, o VLC informou 2 exibidos e 6 perdidos. Após os dois comandos, foram 12 exibidos e 22 perdidos. No início da janela estável, foram 28 exibidos e 38 perdidos. Ao fim, foram 94 exibidos e 38 perdidos. As perdas se concentraram antes da janela estável nessa execução. O resultado não estabelece a causa ou comprova sincronismo de áudio. O relatório está em `benchmarks/results/tv-vlc-frame-counters-smoke`.

No teste de TV com H.264 de 320×180 a 15 FPS, sem comandos, o primeiro quadro foi detectado em 2,03 s. O contador passou de 0 para 9 perdas nos três segundos de aquecimento. A janela seguinte exibiu 44 quadros sem novas perdas. O log capturado não registrou falha `pcm_writei`. A origem das perdas continua sem confirmação. O relatório está em `benchmarks/results/tv-vlc-low-resolution-smoke`.

Os eventos do app entre o comando recebido e o início do desenho ficaram entre 5 e 33 ms no ensaio headless. A entrega do toque pelo Android também compõe a latência visual total. Os detalhes do diagnóstico estão em `feature/vlc-addition`, no arquivo `docs/plan-1-vlc.md`. Os relatórios brutos locais estão em `benchmarks/results/mobile-vlc-final-verify`, `benchmarks/results/mobile-vlc-qt-verify`, `benchmarks/results/mobile-vlc-font-warm-verify` e `benchmarks/results/tv-vlc-font-warm-smoke`. A Mi Box física não foi acessada.

## Histórico da revisão `60eb5430`

O commit `60eb5430`, na branch `feature/plan-1-performance-kmp`, alterou a janela adaptativa de prioridade do torrent. A validação daquela revisão ficou incompleta. A automação foi interrompida antes de uma nova sessão de duas horas.

Os testes unitários e os builds otimizados e release para móvel, TV x86_64 e TV ARMv7 passaram. Os testes de serviço, interrupção de rede, nova tentativa e recuperação passaram nos dois emuladores. O teste de foco de áudio na TV e o de recriação no móvel também passaram.

Na matriz nova, TV/VLC, TV/Media3 e móvel/VLC terminaram. Móvel/Media3 terminou os cenários local e torrent completo antes da interrupção. No móvel/VLC, o p95 da resposta visual variou de 270 a 321 ms e a perda mediana de vídeo de 15,6% a 26,7%. Na revisão anterior, a resposta visual ficou entre 115 e 150 ms e a perda mediana foi de 0%. A diferença apareceu também no arquivo local. O diagnóstico posterior de áudio e fontes está descrito no estado atual. Os dois cenários concluídos do Media3 no móvel registraram 220 e 246 ms de resposta visual.

A meta de quadros lentos da interface continua sem ser atingida nos emuladores. Os resultados de duas horas, reabertura e demais medições abaixo pertencem à revisão anterior, `d4686e42`. Eles ainda não validam o APK atual. A Mi Box física não foi acessada.

## Validação anterior

## Escopo

A validação foi feita nos emuladores Android móvel e Android TV do servidor. A Mi Box física não foi acessada. O desempenho em ARM de 32 bits e a saída HDR e multicanal continuam sem validação física.

Os APKs de teste estão em `benchmarks/candidate`. O manifesto registra checksums, IDs e ABIs. A referência do Plano 0 está em `benchmarks/baseline`. Binários, arquivos de mídia e relatórios brutos ficam fora do Git. O procedimento está em [Medições do Plano 1](../benchmarks/README.md).

## Implementação

- O coordenador compartilhado mantém intenção, fase confirmada, posição e identificadores de preparação e busca. O relógio e a sessão de mídia acompanham esse estado. O monitor de avanço detecta relógios parados. Uma busca com intenção de tocar só é confirmada após avanço do relógio. O player pode tentar novamente uma busca distante.
- O leitor de torrent aguarda peças verificadas e usa offsets de 64 bits. O libtorrent usa leitura e gravação posicionais para evitar que arquivos grandes permaneçam mapeados no espaço de memória do app. O HTTP usa o mesmo leitor. A reserva de leitura se ajusta à taxa e às interrupções. A interface limita percentuais a 0–100 e distingue download, leitura e buffer temporal.
- O cache temporário inativo pode ser limpo no volume afetado. A reserva de 256 MiB é verificada antes e durante a transferência. Sessões abertas e downloads da biblioteca ficam protegidos.
- A espera indica a causa conhecida após 5 s e oferece nova tentativa após 30 s. Pausar preserva a intenção de não retomar. A nova tentativa reutiliza o torrent quando possível. Legendas externas deixam de bloquear o início após 1,5 s.
- O player atualiza a referência ao serviço quando ele se conecta depois da criação da tela. A conexão e a desconexão evitam registros duplicados de eventos. O teste de reconexão confirma a retomada do avanço nas duas plataformas.
- VLC permanece como padrão. Media3 1.8.1 está disponível nas configurações internas, com uma troca para VLC em falhas elegíveis. Erros de execução do MediaCodec também são reconhecidos para permitir essa troca. Os aplicativos oferecem estatísticas locais e exportação de diagnóstico com identificadores removidos.
- Os builds otimizados usam R8 e perfis ART. Regras de reflexão preservam a descoberta de dispositivos de transmissão. Há testes de estado, leitura, cache, busca, recuperação, atualização e recriação.

## Método

A matriz usa o mesmo H.264/AAC sintético para arquivo local, torrent completo e torrent ativo. Cada combinação tem 20 inícios e 60 comandos no primeiro início. O seeder privado limitou o cenário ativo a 1 MiB/s. Cada início ativo verifica que o arquivo ainda estava incompleto. O primeiro comando da TV usa o botão central com os controles ocultos.

Os tempos da tabela são p95 em milissegundos. A latência visual vai do evento Android ao estado desenhado. A confirmação do motor é medida separadamente. A perda de vídeo é a mediana de três amostras estáveis. Quadros lentos da interface são medidos na janela dos comandos. PSS é a mediana em MiB. A janela após dados começa quando os dados iniciais estão disponíveis.

Os emuladores usam renderização por software, o que limita a extrapolação para aparelhos físicos. As métricas de interface e de vídeo medem etapas diferentes. Uma candidata anterior apresentou paradas em uma tentativa concorrente. A leitura de 48 MiB do arquivo baixado coincidiu com o original, e uma repetição avançou por mais de 120 s. A causa daquela parada permanece sem identificação conclusiva.

## Matriz principal

| Plataforma | Motor | Fonte | Primeiro quadro total | Após dados | Comando visual | Confirmação | Interface lenta | Perda de vídeo | PSS |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|
| TV | VLC | Local | 2162 | 2067 | 78 | 68 | 86.3% | 0.0% | 78.8 |
| TV | VLC | Torrent completo | 2487 | 1835 | 84 | 61 | 93.2% | 0.0% | 95.2 |
| TV | VLC | Torrent ativo | 13248 | 1946 | 67 | 53 | 91.3% | 0.0% | 46.4 |
| TV | Media3 | Local | 2298 | 1899 | 64 | 51 | 86.5% | 0.0% | 82.0 |
| TV | Media3 | Torrent completo | 3008 | 1086 | 57 | 45 | 94.8% | 0.0% | 86.2 |
| TV | Media3 | Torrent ativo | 13061 | 1291 | 63 | 50 | 89.9% | 0.0% | 65.8 |
| Móvel | VLC | Local | 2460 | 2290 | 136 | 174 | 53.5% | 0.0% | 76.1 |
| Móvel | VLC | Torrent completo | 2628 | 1915 | 150 | 177 | 52.5% | 0.0% | 93.7 |
| Móvel | VLC | Torrent ativo | 13667 | 2118 | 115 | 171 | 53.8% | 0.0% | 45.9 |
| Móvel | Media3 | Local | 2601 | 2288 | 109 | 97 | 33.8% | 0.0% | 79.2 |
| Móvel | Media3 | Torrent completo | 2441 | 1394 | 105 | 101 | 37.3% | 0.0% | 81.7 |
| Móvel | Media3 | Torrent ativo | 13920 | 1551 | 136 | 126 | 40.2% | 0.0% | 45.8 |

## Critérios e escolha do motor

- Primeiro quadro após dados, meta de até 3 s. Todas as combinações passaram. O tempo total do torrent ativo inclui a espera pelos dados.
- Comando visual, meta de até 150 ms. Todas as combinações passaram. A confirmação do motor tem uma medição própria.
- Interface, meta de menos de 5% de quadros lentos. Fora da meta em 12 das 12 combinações, com valores de 33.8% a 94.8%. A captura separada da TV emulada mostrou atrasos concentrados na emissão de desenho. A meta exige verificação em hardware físico.
- A perda mediana de vídeo nas amostras curtas variou de 0.0% a 0.0%. A matriz usou os motores solicitados. VLC permanece como padrão porque o Media3 não cumpriu todas as metas críticas.

A referência do Plano 0 na TV completou 20 inícios locais com p95 de 1.854 ms, 94,3% de quadros lentos na janela de comandos e PSS de 100,3 MiB. Na candidata, o VLC local registrou p95 de 2.162 ms e PSS de 78,8 MiB. A inicialização local ficou mais lenta nessa comparação. A comparação de latência visual não está disponível na referência. Os cenários de torrent da referência falharam na preparação. As janelas de interface usaram versões diferentes do coletor, o que limita a comparação.

## Recuperação e compatibilidade

A interrupção real do seeder foi confirmada nos dois emuladores. Após uma busca distante, a pausa foi preservada quando a rede voltou, e a reprodução retomou perto da posição solicitada. A opção de nova tentativa foi exibida e acionada na TV e no móvel. O teste de interrupção prolongada confirmou retomada automática nas duas plataformas.

A TV passou no teste de perda transitória e retomada do foco de áudio. O móvel passou na recriação da tela durante pausa, com posição preservada e retomada. A atualização sobre a referência preservou preferências, posição, histórico recente, fila e arquivo nos dois aplicativos.

Um aviso de ANR do SystemUI do emulador móvel bloqueou a leitura da interface em uma tentativa de recuperação. Após fechar o aviso, a repetição passou. O serviço de torrent foi desconectado e reconectado durante reprodução nos dois apps, com avanço confirmado após a reconexão.

Os testes curtos cobriram H.264/AAC e HEVC de 10 bits em MKV com múltiplas faixas e legendas. O VLC abriu os arquivos HEVC de 1080p e 4K nos dois emuladores. Nos testes solicitados com Media3 para esses arquivos, a reprodução terminou no VLC após a troca por falha do codec. A comparação de desempenho do Media3 em HEVC permanece sem validação. A saída HDR e o áudio multicanal exigem equipamento compatível. O APK ARMv7 foi compilado e não executado fisicamente.

Na API 21, a reprodução passou para arquivo local, torrent completo e torrent ativo. Quando Media3 foi solicitado, os três cenários recorreram ao VLC. A execução nativa do Media3 na API 21 permanece sem validação.

## Inicialização

O Macrobenchmark executou 20 lançamentos frios por configuração. Os valores são p95 até a exibição inicial em milissegundos. Essa métrica não confirma, sozinha, que a tela já está utilizável.

| Plataforma | R8 sem perfil | R8 com perfil | Sem R8 com perfil |
|---|---:|---:|---:|
| Móvel | 962 | 821 | 879 |
| TV | 855 | 849 | 917 |

## Medições complementares

Na comparação anterior com quatro pares locais alcançáveis, o limite 200 permitiu quatro conexões e o limite 2 permitiu duas. A taxa média foi de 219 e 108 KiB/s, respectivamente. A mediana de CPU do app foi de 3% de um núcleo nas duas passagens, com PSS de aproximadamente 66 MiB. A amostra de três inícios por limite usou uma compilação anterior. O limite padrão de 200 foi mantido. A coleta separada de CPU dessa compilação registrou 42,5% de um núcleo do app no cenário ativo e 0% nos processos de codec identificados.

Os cenários de torrent usaram o HTTP interno. A coleta não demonstrou um custo material isolado do HTTP que justificasse um protótipo de acesso direto do Media3. O custo individual dessa camada continua sem medição isolada.

## Reprodução de duas horas

Os dois emuladores reproduziram simultaneamente durante duas horas um MKV sintético 1080p com bitrate variável, duas faixas de áudio e legendas. O seeder privado limitou a transferência por dispositivo a 425.000 bytes/s. A reprodução terminou ainda em andamento. Os testes de busca distante e interrupção de rede foram executados separadamente.

| Plataforma | Duração da coleta | Posição final | Vídeo perdido | PSS inicial | PSS final | Pico de PSS |
|---|---:|---:|---:|---:|---:|---:|
| TV | 7233 s | 7208 s | 0.32% | 100.0 MiB | 115.3 MiB | 116.1 MiB |
| Móvel | 7231 s | 7204 s | 0.01% | 98.4 MiB | 113.7 MiB | 114.4 MiB |

O PSS foi coletado a cada cinco minutos. Os valores inicial e final são as medianas dos primeiros e últimos 20 minutos. O crescimento ficou abaixo do limite de investigação de 20 MiB nos dois casos. A leitura e gravação posicionais do libtorrent reduziram a residência de páginas de arquivos grandes observada nas passagens anteriores. Os testes de offsets acima de 4 GiB usam arquivos esparsos. A leitura sustentada de um arquivo real acima de 4 GiB permanece pendente.

O teste de fechamento e reabertura confirmou a liberação de memória e a manutenção do mesmo processo nas duas plataformas. As medições após o fechamento foram feitas cinco segundos depois de encerrar a tela do player.

| Plataforma | Abertura | PSS durante | PSS após fechar | Memória nativa durante | Memória nativa após fechar |
|---|---:|---:|---:|---:|---:|
| TV | 1 | 94.2 MiB | 69.0 MiB | 43.7 MiB | 18.4 MiB |
| TV | 2 | 95.6 MiB | 69.9 MiB | 43.7 MiB | 18.4 MiB |
| Móvel | 1 | 95.8 MiB | 72.9 MiB | 43.8 MiB | 19.2 MiB |
| Móvel | 2 | 96.6 MiB | 74.2 MiB | 43.8 MiB | 19.2 MiB |

## Inicialização com MKV longo

Foram executados 20 inícios em transferência por plataforma com o mesmo MKV de duas horas. Os tempos após dados são p95. O maior tempo mostra a pior abertura observada.

| Plataforma | Após dados | Maior tempo após dados | Aberturas acima de 3 s |
|---|---:|---:|---:|
| TV | 2008 ms | 2162 ms | 0 de 20 |
| Móvel | 2384 ms | 2617 ms | 0 de 20 |

Em duas sondagens adicionais no emulador móvel, houve esperas de 26,9 s e 28,2 s após a disponibilidade dos dados. A causa dessas ocorrências isoladas permanece sem identificação conclusiva. As 20 aberturas repetidas acima não reproduziram a demora.

Os APKs otimizados de teste usam certificado de depuração com `debuggable=false`. A distribuição exige assinatura própria. O APK ARMv7 foi compilado e ainda precisa ser executado na Mi Box.
