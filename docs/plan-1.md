# Plano 1 — Desempenho e estabilidade do Popcorn Time

**Objetivo:** reproduzir filmes grandes com fluidez, manter os controles responsivos durante downloads e recuperar a reprodução quando faltarem dados. Cada etapa deve funcionar no Android móvel e no Android TV. A Mi Box física é a referência de desempenho para TV.

**Decisão atual.** Usar a integração direta do LibVLC do Plano 0 no celular e na TV. A integração experimental do Plano 1 foi preservada em `feature/vlc-addition`. As melhorias independentes de torrent, interface e empacotamento permanecem nesta branch. O histórico dos testes da integração experimental está no relatório de validação.

## Ponto de partida

- A Mi Box testada tem Android 12, sistema ARM de 32 bits e cerca de 2 GB de RAM. O projeto ainda suporta Android 5, API 21.
- O teste anterior manteve aproximadamente 24 FPS com vídeo sintético HEVC 4K de 10 bits a 30 Mb/s. Em outras execuções, a interface registrou entre 6,77% e 12,78% de quadros lentos. Uma execução também registrou 1,31 s para o comando ADB que enviava o primeiro toque do controle. Esse tempo inclui o próprio ADB e precisa ser reavaliado com instrumentação dentro do app.
- A reprodução atual combina LibVLC, um servidor HTTP interno e um leitor que espera pelas peças verificadas do torrent. A interface já reduz atualizações do relógio e da sessão de mídia. Essas melhorias são o ponto de partida.
- Ainda falta medir uma sessão de duas horas com arquivos representativos, incluindo vídeo de bitrate variável, MKV com várias faixas, buscas distantes e download concorrente. **Esse é o teste que mais se aproxima do problema relatado.**

## Sequência de implementação

### 1. Criar uma linha de base reproduzível

**Entrega:** um procedimento automatizável que produza resultados comparáveis entre duas versões instaladas.

1. Identificar o estado exato do código e guardar o APK otimizado atual e seu checksum. O diretório contém alterações anteriores e arquivos ainda fora do índice do Git. Preservá-los ao preparar a implementação.
2. Reaproveitar o teste com seeder local já usado na Mi Box. Versionar o procedimento e os scripts necessários para gerar os fixtures ou apontar para arquivos autorizados. Os testes devem funcionar sem depender do catálogo público, de peers desconhecidos ou de arquivos temporários de uma sessão anterior.
3. Medir três caminhos com o mesmo vídeo e a mesma faixa de áudio: arquivo local completo, torrent completo servido pelo app e torrent em transferência. A comparação ajuda a separar problemas de decodificação, leitura e disponibilidade de dados.
4. Adicionar marcas de tempo monotônicas para `abrir tela`, `metadados prontos`, `dados iniciais disponíveis`, `preparar player`, `primeiro quadro`, `início/fim de espera`, `comando recebido` e `estado exibido`. Registrar também posição, causa da espera e decodificador ativo quando disponíveis.
5. Rodar com APK sem depuração. Fazer uma passada com coleta leve e reservar Perfetto, inspeção de threads e amostras detalhadas de CPU para passadas separadas. Medir CPU do app **e** processos de codec quando identificáveis. Separar quadros lentos da interface de quadros de vídeo perdidos.
6. Registrar modelo, API, ABI, espaço livre, versão do APK, arquivo, motor, tipo de fonte, resolução de saída e condição de rede. Usar a mesma unidade e o mesmo procedimento para comparar as versões. Marcar métricas indisponíveis explicitamente.

Usar `StartupTimingMetric` e `FrameTimingMetric` onde disponíveis. Para o controle, medir do evento Android até a atualização visual em um quadro da interface e registrar separadamente quando o motor confirma a pausa ou a retomada. [Métricas do Android Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics)

**Conclusão da etapa:** existe uma tabela de linha de base para TV e celular, com os dados brutos. Emulador móvel serve para validar comportamento. Desempenho móvel fica pendente até haver um aparelho físico medido.

### 2. Corrigir controles, relógio e ciclo de vida no VLC

**Entrega:** uma versão utilizável que resolve o botão travado, o relógio em `0:00` e as esperas sem explicação, mantendo o motor atual.

- Introduzir um coordenador de sessão em `base` e manter os fragments existentes como apresentação. O estado compartilhado deve ter `fase`, intenção de tocar, posição em milissegundos, duração opcional, posição de buffer opcional, possibilidade de busca e motivo de espera ou erro. Fases iniciais: preparando, pronto, reproduzindo, pausado, aguardando dados, buscando, concluído e erro.
- Usar eventos do motor para confirmar mudanças de fase. Para o relógio, ler a posição no máximo a cada 500 ms com controles visíveis ou legendas que precisem dessa atualização e a cada 1 s nos demais casos. Atualizar o texto apenas quando mudar o segundo exibido. Manter as atualizações de legenda separadas da reconstrução dos controles. Exibir `--:--` para duração desconhecida.
- Fazer o primeiro comando de pausa funcionar com a interface oculta. Consumir uma ação por toque, ignorar repetições de play/pause e preservar o comportamento de avanço e retrocesso prolongados. Com os controles visíveis, o botão central aciona o item em foco. Durante a espera por dados, pausar deve cancelar a intenção de retomar automaticamente.
- Usar uma única fonte de estado para ícone, cronômetro e `MediaSession`. Atualizar a sessão de mídia imediatamente em pausa, retomada, busca e erro. Durante reprodução contínua, publicar a posição em intervalos de até 5 s. Preservar foco de áudio, legendas, seleção de faixa e saída externa onde já funcionam.
- Dar um identificador a cada preparação e busca. Ignorar callbacks antigos após troca de fonte, fechamento da tela ou reconstrução da superfície. Cancelar timers e leitores ao sair. Manter apenas um motor e uma sessão de mídia ativos.
- Remover a espera indefinida por legendas externas de `PlaybackStartGate`. Usar até 1,5 s de espera quando já houver uma solicitação de legenda em andamento. Depois disso, iniciar o vídeo e anexar a legenda quando chegar, desde que a sessão e a preferência de idioma continuem válidas.

**Testes obrigatórios:** primeiro toque na TV com controles ocultos, pausa durante carregamento, toque repetido, relógio com reprodução confirmada, busca seguida de pausa, voltar durante preparação, legenda atrasada, perda de foco de áudio e recriação da tela no celular. Testar as transições com motor simulado e confirmar os casos principais no app instalado.

### 3. Separar download, leitura e buffer de reprodução

**Entrega:** a barra só mostra o que o app sabe e o player recupera a reprodução sem perder posição ou intenção de pausa.

- **Download** mede os bytes verificados do arquivo selecionado sobre seu tamanho total. **Reserva de leitura** mede bytes consecutivos disponíveis a partir da posição atual de leitura. **Buffer do player** usa a posição temporal informada pelo motor, quando disponível. Percentuais ficam entre 0 e 100. Quando não houver medida temporal confiável, mostrar o estado da espera sem preencher uma barra estimada.
- Manter o libtorrent como fonte de verdade. Em `stream-torrent`, compartilhar a lógica de espera e leitura verificada entre o HTTP atual e qualquer acesso direto futuro. Usar offsets e tamanhos `long`. Limitar cada leitura ao intervalo confirmado. Tratar arquivo esparso, peça compartilhada entre arquivos, cancelamento e atraso na gravação. Só devolver fim de arquivo ao chegar ao tamanho real. Uma peça ainda indisponível gera espera cancelável, nunca um fim de filme.
- Em cada busca, priorizar a nova região e remover a urgência de regiões abandonadas sem alterar a seleção persistente de arquivos. Separar pedidos breves do demultiplexador, como o índice no fim de um MKV ou o `moov` de um MP4, da janela principal de reprodução. Fazer o teste de busca rápida repetida antes de aumentar o tamanho dessa janela.
- Começar com a janela de prioridade atual e ajustar uma variável de cada vez. Quando houver bitrate confiável, testar reserva inicial de **5 s** em conexão estável e de **15 s** quando a taxa estiver oscilando. Após duas interrupções em 60 s, testar uma reserva de até **30 s**, respeitando o limite de peças e o orçamento de memória. Usar a taxa efetiva de avanço de peças verificadas em uma janela móvel de 10 s. Com bitrate desconhecido, manter a regra atual por bytes e deixar a estimativa de tempo indisponível. A reserva em disco e a alocação do player em RAM têm orçamentos independentes.
- Após 5 s sem dados utilizáveis, mostrar a causa quando conhecida, como **Aguardando dados**, **Rede desconectada** ou **Espaço insuficiente**. Deixar o libtorrent cuidar da reconexão. Depois de 30 s sem avanço, oferecer **Tentar novamente** e **Voltar**. Se os dados voltarem, retomar da última posição confirmada quando a intenção ainda for tocar. Preservar o mesmo torrent ao tentar novamente sempre que a sessão estiver íntegra.
- Verificar espaço livre no volume efetivo antes de gravar e durante transferências. Usar reserva inicial de **256 MiB livres** e suspender gravações abaixo desse piso. Limpar somente cache temporário inativo, do mais antigo ao mais recente. Excluir da limpeza sessões abertas e downloads da biblioteca. Quando não houver espaço recuperável, mostrar quanto está disponível e preservar os downloads existentes.

**Testes obrigatórios:** peças fora de ordem, busca para região incompleta, falta temporária de peers, perda e volta da rede, erro de disco, fim de arquivo, índice no fim, offsets acima de 4 GiB e interrupção durante fechamento. A Mi Box tinha cerca de 1,5 GiB livres na última inspeção. Para testar offsets grandes, usar um fixture esparso controlado. A validação de leitura sustentada de um arquivo real acima de 4 GiB exige um volume de teste com espaço suficiente.

### 4. Estabilizar o VLC na interface de reprodução

**Entrega.** Reprodução com a integração direta anterior, controles e recuperação de espera.

1. Manter a integração direta com LibVLC do Plano 0 para a superfície, faixas, legendas e ciclo de vida.
2. Preservar as correções independentes de torrent e interface que sejam compatíveis com o player anterior.
3. Medir a reprodução com arquivos autorizados e verificar a sincronização de áudio e vídeo quando houver equipamento adequado.
4. Usar testes curtos vinculados ao sintoma observado. Executar testes longos apenas quando houver uma questão de estabilidade que os exija.

### 5. Otimizar interface, memória e empacotamento

**Entrega:** ganhos mensuráveis nos pontos quentes sem exigir o redesign do Plano 4.

- Tirar do caminho principal leitura de disco, parsing de legendas, operações de fila, carregamento de imagens e consultas repetitivas ao estado do torrent. Reaproveitar os executores existentes onde houver um dono claro. Substituir atualizações da linha inteira de controles por atualizações do item que mudou.
- Medir catálogo e navegação durante a reprodução. Carregar pôsteres no tamanho exibido, cancelar pedidos de cartões reciclados e evitar decodificar imagens grandes ao abrir o player. Priorizar esses ajustes conforme as capturas, sem migrar telas para Compose nesta etapa.
- Comparar o limite atual de conexões do libtorrent com um valor menor usando um cenário com múltiplos peers. Manter o menor limite que reduza CPU ou memória sem derrubar de forma material a taxa de download nos mesmos testes. Respeitar um limite explícito já escolhido pelo usuário.
- Adicionar um build móvel otimizado para comparar com o build de TV, preservando IDs, assinaturas e dados das instalações de teste. Medir R8 e Baseline Profiles separadamente. Ao testar R8, validar caminhos de JNI, injeção, serialização, catálogo e player com o APK efetivamente reduzido. Gerar perfis para abertura, catálogo, detalhes e player. [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview)
- Adicionar **Estatísticas de reprodução** em ambos os apps. Mostrar motor, codec, decodificador, posição, quadros perdidos quando disponíveis, taxa de transferência, tipo de espera e espaço livre. Manter a coleta detalhada sob demanda e permitir exportar o diagnóstico localmente, com URLs, nomes de arquivos, caminhos pessoais e identificadores de torrents removidos.

## Matriz de validação e aceite

Rodar com fixtures autorizados. Cobrir MP4 H.264/AAC e MKV HEVC Main 10, com múltiplas faixas e legendas. Incluir um cenário 1080p de longa duração e 4K no hardware que suporte o formato. Testar arquivo local, torrent completo e torrent ativo, com rede estável, queda de rede, busca para dados ausentes, cancelamento e reinício do app. Adicionar HDR e áudio multicanal aos testes de compatibilidade onde houver equipamento para verificar a saída.

| Indicador | Critério de aceite |
|---|---|
| Abertura a frio | p95 até **2 s** entre lançamento e primeira tela utilizável, em 20 execuções por aparelho |
| Resposta aos comandos | p95 até **150 ms** do evento Android à confirmação visual, em pelo menos 60 ações por aparelho, incluindo controles ocultos e download ativo |
| Primeiro quadro | p95 até **3 s** após dados iniciais suficientes, em 20 inícios por cenário principal. Registrar também o tempo total desde **Assistir** |
| Fluidez | **Zero** perdas de quadros de vídeo em reprodução estável nos formatos suportados, conforme a orientação posterior do usuário. Conferir os contadores, a apresentação e a sincronização de áudio e vídeo. Menos de **5%** de quadros lentos nas jornadas de interação medidas |
| Reprodução contínua | **2 h** com vídeo representativo em cada aparelho físico de referência, sem crash, ANR, reinício espontâneo do player ou interrupção inexplicada |
| Rede instável | Pausa e navegação continuam responsivas. Após voltarem os dados necessários, a reprodução retoma da posição esperada quando o usuário deixou a intenção de tocar |
| Memória | Medir PSS a cada 5 min no teste longo. Comparar a mediana dos primeiros e últimos 20 min após aquecimento. Investigar aumento acima de **10% ou 20 MiB, o que for maior**, e confirmar a liberação ao fechar e reabrir o player |
| Compatibilidade | Atualização sobre a versão instalada preserva preferências, histórico de posição e downloads. Smoke test na API 21 e na Mi Box ARM de 32 bits |

Em cenário abaixo do bitrate exigido pelo vídeo, medir a qualidade da recuperação e a resposta dos controles. Em cenário com dados suficientes, uma interrupção continua sendo falha mesmo que o FPS médio seja bom.

## Instruções para execução no Luna 6 Max

- **Executar uma etapa por vez.** Começar por linha de base, controles e leitura. Dentro de cada etapa, enviar alterações pequenas com teste de regressão ligado ao sintoma corrigido.
- **Verificar o caminho real nas duas interfaces.** Rodar `./gradlew :base:testDebugUnitTest :stream-torrent:testDebugUnitTest :mobile:assembleDebug :tv:assembleDebug` nas mudanças compartilhadas. Para medir a Mi Box, gerar `./gradlew -PtvAbi=armeabi-v7a :tv:assembleOptimized`. Repetir a matriz crítica nos APKs escolhidos para entrega.
- **Guardar evidência suficiente para outra sessão continuar.** Ao fechar uma etapa, registrar o que mudou, comandos executados, APK exato, métricas antes/depois, testes pendentes e o próximo item. Se um limiar falhar, anexar o cenário reproduzível e corrigir a causa antes de promover a alteração.
- **Entregar a configuração vencedora nas duas plataformas.** Validar atualização sem apagar dados, conservar o APK anterior para recuperação e validar a integração direta do LibVLC durante a estabilização. O relatório final identifica quais metas passaram, quais falharam e quais ficaram sem validação física. Só declarar ganho no aparelho que foi medido.

O Plano 1 termina com **APKs validados e testes reproduzíveis** que mostram se os três sintomas foram resolvidos: vídeo que anda e trava, relógio parado e controle lento enquanto o torrent baixa.
