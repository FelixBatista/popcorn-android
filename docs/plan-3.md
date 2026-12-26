# Plano 3 — Funcionalidades e experiência de streaming

Implementar biblioteca, continuidade, controles de reprodução, descoberta e integração entre dispositivos. Usar Luna 6 como coordenador e até três agentes Luna 6 implementadores por rodada. Cada agente entrega código, testes próprios executados e evidência reproduzível. O coordenador mantém os contratos, liga as entregas ao aplicativo e testa o conjunto.

## Escopo e ponto de partida

- **Android móvel e Android TV** recebem os recursos de streaming aplicáveis. Manter Android API 21 e TV ARMv7, com a Mi Box como referência física. **Desktop Linux e Windows** recebe os recursos portáveis de biblioteca, perfis, player, descoberta e downloads quando houver suporte do motor. Watch Next fica na TV, PiP de vídeo e bloqueio de toque ficam no celular e os fluxos de pareamento desta entrega são entre celular e TV.
- Partir da integração direta do LibVLC e da fila do Plano 1. No Android, `PlaybackResumeStore` já persiste posições e recentes, `PlaybackCheckpointPolicy` limita gravações e o celular já tem controles de faixa, velocidade e PiP. No desktop, `AppStore` guarda posição e fila. Inventariar as chamadas desses caminhos antes de adicionar funcionalidades. [Plano 0](plan-0.md) · [Plano 1](plan-1.md)
- Biblioteca, histórico, perfis e recomendações ficam no aparelho por padrão. O usuário habilita Watch Next e o pareamento local. A interface segue as telas existentes e o hardware define as ações disponíveis. Reusar os contratos dos Planos 0 e 1. [Plano de privacidade](plan-privacy.md)

## Preparação pelo coordenador

1. Registrar branch, revisão, estado do diretório de trabalho e resultados iniciais de build e testes. Na elaboração deste plano, o projeto estava em `feature/plan-1-performance-kmp` com ajustes locais de Settings. Usar como base uma revisão identificada que inclua os ajustes quando estiverem integrados. Se ainda estiverem em andamento, criar worktrees a partir de uma revisão confirmada e incorporar os ajustes pelo fluxo de integração, preservando o diretório original.
2. Criar uma branch de integração `feature/plan-3-streaming` e uma worktree com branch por tarefa. Publicar um commit inicial com os contratos abaixo, implementações de teste e pontos de encaixe mínimos. Marcar o commit-base de cada despacho. A worktree de cada agente tem seus próprios artefatos de build e fixtures. O coordenador reserva porta e serial ADB por rodada, além das portas de seeder, servidores e descoberta local.
3. Medir a linha de base curta com o APK de referência e mídia sintética. Registrar tempo de abertura de catálogo, primeiro quadro, resposta ao controle e PSS após a reprodução. Reusar o seeder e os scripts do projeto. Executar na Mi Box antes da promoção e usar os emuladores do servidor para os ciclos de desenvolvimento. [Harness e fixtures](../benchmarks/README.md)
4. Fixar versões de dependências em um único commit do coordenador. Para Room, começar a prova com a linha 2.7, que oferece KMP, e validar a resolução e a execução em API 21 e JVM antes de escolher a versão. Se o conjunto de dependências ficar incompatível com API 21, manter o contrato e registrar a decisão de armazenamento após verificar um adaptador SQLite compatível. [Histórico de versões do Room](https://developer.android.com/jetpack/androidx/releases/room)

### Contratos para trabalhar em paralelo

Os nomes abaixo são provisórios até o commit inicial. Usar interfaces pequenas em `shared` para regras reutilizáveis. As integrações Android pertencem a `base`, `mobile` e `tv`. O desktop usa adaptadores JVM.

| Contrato | Invariantes |
| --- | --- |
| Identidade e perfil | Filme usa provedor e ID estável. Episódio inclui a série e o ID estável do episódio, com temporada e número para ordenação. Arquivos locais usam identidade própria. A posição pertence à obra e à edição quando conhecida. Identidade de fonte e ID de perfil são campos separados. Todas as consultas pessoais recebem um perfil explicitamente. |
| Biblioteca e progresso | Consulta observável, paginada e escrita fora da thread de UI. Posição, conclusão, presença na lista de retomada, histórico e coleção são estados distintos. Eventos de progresso têm sessão e revisão para impedir que callbacks antigos recuperem um item removido ou reiniciado. |
| Sessão de reprodução | Eventos confirmados de abertura, reprodução, busca concluída, pausa, conclusão, erro e saída. Comandos são explícitos e carregam ID de sessão. O estado inclui origem, duração opcional, posição confirmada, capacidades e disponibilidade para busca. O motor continua sendo o dono da reprodução. |
| Catálogo e fontes | Metadados desconhecidos são opcionais. A seleção de fonte recebe os sinais disponíveis e devolve uma recomendação com motivo. A busca e a recomendação recebem registros do catálogo e do perfil por interfaces injetáveis. |
| Fila e rede | Fila existente continua sendo dona dos arquivos. Novos agendamentos recebem perfil, política de rede, orçamento de disco e origem manual ou automática. Comandos de dispositivos usam IDs de mídia e operações tipadas. A camada de pareamento autentica o dispositivo e a camada de produto valida perfil, permissão e sessão. |

Cada pacote trabalha em arquivos próprios de implementação, UI e teste. Criar componentes de tela por pacote, com recursos prefixados pela funcionalidade. O coordenador é o único editor dos pontos compartilhados, como Gradle, manifestos, bindings, rotas, controllers e fragments existentes. Se um pacote precisar de um ponto novo, o agente entrega a assinatura e um teste de contrato. O coordenador liga a chamada em um commit próprio.

## Pacotes de implementação

Cada pacote abaixo é uma tarefa para um agente. A dependência declarada bloqueia apenas o teste integrado. O desenvolvimento e os testes do pacote começam com as implementações de teste dos contratos.

### A — Persistência, identidade e migração

**Entrega.** Implementar o repositório de perfis, progresso, biblioteca e coleções com esquema versionado, índices por perfil, IDs únicos e migrações transacionais. Preferir Room conforme a prova inicial. Manter um armazenamento por instalação. No Android, importar os recentes legíveis de `PlaybackResumeStore` para o perfil inicial. Para posições legadas que só possam ser identificadas quando o título abrir, usar leitura legada na primeira abertura do perfil inicial e registrar a importação individual. No desktop, importar as posições de `AppStore` com correspondência confirmada. Preservar dados legados e a fila. A migração precisa poder ser retomada e dar precedência a um checkpoint já gravado no novo repositório.

**Aceite e testes do agente.** Testar IDs homônimos entre provedores, filme e episódio distintos, registros repetidos, malformados e com duração desconhecida, escrita concorrente e interrupção durante migração. Testar segunda execução e leitura das posições existentes. Incluir teste Android de atualização com dados legados, teste em JVM com arquivo de estado anterior e teste de integração que conclui a migração após reiniciar o processo.

### B — Continuar assistindo e biblioteca

**Entrega.** Implementar componentes para **Continuar assistindo**, **Minha lista** para assistir depois, **Favoritos**, histórico, assistidos e coleções nomeadas. Exibir progresso nos cartões quando a duração for conhecida. Oferecer **Retomar**, **Reiniciar**, **Remover de Continuar assistindo** e **Limpar histórico**, com cada ação afetando o estado correspondente. Mostrar downloads concluídos que possam ser abertos offline e tratar arquivos removidos. Organizar por gênero, ano e classificação disponíveis. Reusar modelos e componentes de catálogo e downloads existentes.

**Aceite e testes do agente.** Abrir filme e episódio na posição esperada depois de encerrar o processo. Remover da faixa de retomada mantendo a posição, reiniciar desde zero e marcar conclusão com evento real de fim. Validar restauração de foco na TV, lista vazia e paginada, toque no celular e reabertura offline de download. Exercitar os componentes com repositório simulado e repetir a retomada com A integrado.

### C — Áudio, legendas e preferências de faixa

**Entrega.** Usar o adaptador do LibVLC para listar e selecionar áudio, legendas internas e legendas externas. Persistir preferências de idioma por perfil com correspondência de `pt-BR` e `pt-PT` e fallback para português quando a variante não estiver disponível. Expor legendas forçadas e descritivas quando o motor ou catálogo as identificar. A escolha manual vale para a sessão atual. Oferecer ajuste de sincronização e estilo de legenda com tamanho, cor, fundo e contorno nas renderizações compatíveis. Mostrar a capacidade ao usuário quando o motor não aceitar determinado ajuste. Vincular legendas baixadas à sessão e ao idioma que originaram o pedido.

**Aceite e testes do agente.** Fixtures próprios com duas faixas de áudio e legendas interna e externa. Verificar precedência entre seleção manual, variante regional e padrão. Cobrir desativação de legenda, atraso positivo e negativo, troca de fonte com resposta atrasada de legenda e perfil com outra preferência. Exercitar seleção em app móvel, com D-pad e no desktop conforme as capacidades.

### D — Controles avançados do player

**Entrega.** Reusar controles existentes e acrescentar saltos de ±10 s, aceleração progressiva ao segurar o botão, proporção, velocidade, temporizador, bloqueio de toque no celular e estatísticas técnicas da sessão. Gerar miniaturas sob demanda, com uma decodificação em andamento, cache limitado e dados já disponíveis. Durante uma busca rápida, conservar apenas o pedido mais recente e manter o feedback temporal quando faltar imagem. Cancelar o trabalho ao fechar a barra ou trocar de sessão. No celular, verificar suporte a PiP em tempo de execução e preservar a sessão e a posição ao abrir, fechar e retornar. O Android TV restringe PiP a categorias que excluem reprodução de mídia. [PiP no Android](https://developer.android.com/develop/ui/views/picture-in-picture) · [Multitarefa no Android TV](https://developer.android.com/training/tv/get-started/multitasking)

**Aceite e testes do agente.** Simular relógio, sessões e busca. Cobrir início e fim do vídeo, duração desconhecida, toque curto e pressionado, cancelamento de miniatura antiga, temporizador após troca de mídia e estatísticas quando uma métrica estiver indisponível. Testar PiP durante reprodução e pausa, saída sem sessão duplicada, API legada e retorno de foco por D-pad. Medir o efeito das miniaturas sobre memória e quadros perdidos com fixture autorizado.

### E — Fontes, qualidade e economia de dados

**Entrega.** Estender a política de `DefaultQuality` e os seletores existentes. Excluir da recomendação automática fontes com incompatibilidade conhecida ou requisito de disco superior ao orçamento. Ordenar as elegíveis por preferência de conexão, compatibilidade e resolução do aparelho, taxa necessária versus taxa efetiva, disponibilidade de peers, áudio e legenda. Para metadados ausentes, sinalizar incerteza e preservar a seleção manual. Usar bitrate fornecido ou estimativa por tamanho e duração confiáveis. Respeitar o teto e a política escolhidos para Wi‑Fi, Ethernet e conexão medida. Na troca manual de fonte, confirmar equivalência temporal antes de retomar. Se a equivalência for desconhecida, oferecer início do zero com confirmação. Em falha de preparação, conservar a escolha anterior ou permitir retornar sem perder o checkpoint.

**Aceite e testes do agente.** Casos tabelados para preferências, bitrate desconhecido, rede oscilante, disco insuficiente, decodificador incompatível, ausência de seeds, idiomas, empates determinísticos e nenhuma opção recomendável. Em duas versões de um fixture, confirmar posição e intenção de pausa após troca compatível. Exercitar o seletor real no móvel, na TV e no desktop quando a origem for suportada.

### F — Séries, próximo episódio e marcadores

**Entrega.** Ordenar temporadas e episódios, mostrar assistidos e novos e escolher o próximo episódio disponível com base no catálogo. Implementar autoplay configurável com contagem regressiva e cancelamento. Separar preparar metadados de iniciar transferências. Usar o contrato da fila e respeitar o orçamento de rede e disco para antecipação. Exibir **Pular abertura** e **Pular créditos** somente com marcador válido para a edição atual e alvo buscável. A falta de marcador mantém os controles usuais.

**Aceite e testes do agente.** Testar ordem numérica, passagem de temporada, episódios especiais, próximo indisponível, cancelamento por Voltar ou pausa, fim repetido, perda de rede, troca de sessão e marcador fora da duração ou de outra edição. Em app, rodar dois episódios sintéticos e confirmar contagem, cancelamento e persistência de conclusão com A integrado.

### G — Busca e recomendações locais

**Entrega.** Estender a busca por título, ator, diretor e gênero conforme a cobertura dos provedores. Combinar filtros de gênero, ano e classificação, sugerir termos durante a digitação e tolerar pequenos erros com ordenação determinística. Cancelar consultas obsoletas e manter resultados úteis em falhas parciais. Adicionar busca por voz no Android quando houver serviço compatível, com entrada por texto disponível. Calcular recomendações por perfil a partir de gêneros e títulos do histórico local. Mostrar similares com os metadados disponíveis e um catálogo de descoberta para perfis novos.

**Aceite e testes do agente.** Incluir catálogos de teste com acentos, grafias parecidas, elenco e direção ausentes e filtros combinados. Confirmar que consulta antiga não substitui resultado novo e que recomendações de dois perfis são independentes. Exercitar texto, voz indisponível e navegação de resultados por teclado e D-pad.

### H — Perfis e controle parental

**Entrega.** Implementar chegada ao perfil padrão, criação, troca e exclusão de perfis, perfil infantil e PIN para ações de responsável. Usar mecanismo de armazenamento de credenciais da plataforma e biblioteca estabelecida para verificação do PIN. Aplicar política de classificação nos resultados, detalhes, reprodução, downloads, deep links, Watch Next e operações de dispositivos. Definir o tratamento de classificação desconhecida para o perfil infantil como restrito até revisão do responsável. Toda operação assíncrona conserva o perfil de origem e revalida o destino quando necessário.

**Aceite e testes do agente.** Exercitar dois perfis com o mesmo título, alternância com reprodução ativa, histórico e coleções isolados, PIN inválido, classificação ausente, deep link restrito e troca de perfil durante resposta tardia. Validar a autorização do fluxo integrado em B, G, I, J e L.

### I — Downloads inteligentes e offline

**Entrega.** Estender o agendamento da fila de Android e desktop. Enfileirar episódio seguinte quando o usuário habilitar a função e as políticas de rede, capacidade do volume e cota permitirem. Usar chave idempotente por perfil, mídia e edição. Priorizar ações manuais, pausar automações sob pressão de espaço e manter cancelamento explícito após reiniciar. Manter arquivos manuais e em uso ao aplicar a política de retenção. Incluir indicador de disponibilidade offline depois de verificar a presença do arquivo e a conclusão da transferência.

**Aceite e testes do agente.** Usar relógio, rede e disco simulados para falta de espaço, troca de volume, duplicação, conexão medida, pausa, reinício, conflito com download manual e remoção externa do arquivo. Usar seeder local para concluir, reiniciar a aplicação sem rede e abrir a mídia. Integrar os gatilhos de F e as restrições de H antes de habilitar o agendamento.

### J — Watch Next no Android TV

**Entrega.** Publicar e atualizar uma entrada por filme ou episódio elegível no launcher quando o usuário ativar a integração. Remover entradas ao concluir, remover da retomada, desativar o recurso ou trocar de perfil. Respeitar remoções pelo usuário no launcher, quando sinalizadas. Usar deep link com ID estável, validado pelo app antes de autorizar a abertura e consultar o checkpoint. Representar suporte ausente com a biblioteca interna disponível. Reusar o padrão existente de integração com o launcher em `tv/service` quando aplicável. [Watch Next](https://developer.android.com/training/tv/discovery/watch-next-add-programs) · [Diretrizes de Watch Next](https://developer.android.com/training/tv/discovery/guidelines-app-developers)

**Aceite e testes do agente.** Simular provedor do launcher e testar criação, atualização, deduplicação, remoção, troca de perfil, launcher indisponível e título não resolvível. Confirmar visualmente o cartão e a retomada no launcher da TV compatível. Se a imagem de emulador não exibir o recurso, registrar o resultado do provider e repetir a jornada no hardware compatível antes de promovê-la.

### K — Pareamento e transporte local

**Entrega.** Implementar descoberta e pareamento explícito celular–TV na LAN com confirmação em ambos os lados, canais autenticados e criptografados por biblioteca estabelecida, credenciais revogáveis e versão de protocolo. Tratar disponibilidade de rede, tempo limite, reconexão e mudanças de endereço. Entregar operações de transporte tipadas e um par de implementações de teste para L. O endpoint de comandos tem escopo próprio e a mídia continua pelo caminho autorizado da sessão.

**Aceite e testes do agente.** Exercitar dois processos em ambiente isolado, confirmação e cancelamento, expiração, revogação, reconexão, incompatibilidade de versão, credencial inválida e mensagem repetida. Confirmar a jornada celular–TV em rede de teste e encerrar a publicação local quando o usuário desativar o recurso.

### L — Sincronização, controle remoto e transferência

**Entrega.** Sobre o transporte de K, disponibilizar controle remoto com estado confirmado pela TV, sincronização opt-in de progresso e biblioteca e transferência da reprodução. Sincronizar IDs, revisões e alterações por perfil associado explicitamente. Propagar remoções e impedir duplicação ou ressurreição por atualização antiga. Usar a posição confirmada e a edição da obra para transferir. A origem mantém o estado até o destino confirmar que preparou e abriu a sessão; em falha, permitir continuar na origem. O destino resolve a própria fonte, verifica perfil e respeita a política de rede local. Transmitir metadados mínimos, evitando caminhos locais, credenciais e URLs de fontes.

**Aceite e testes do agente.** Com transporte simulado, testar comandos repetidos e atrasados, conflito offline, exclusão seguida de reconexão, restrição de perfil, destino sem fonte compatível e falha no meio da transferência. Com K integrado, parear dois aparelhos, sincronizar em ambos os sentidos, transferir preservando a posição e revogar. Registrar o comportamento quando a origem estava pausada.

## Rodadas, integração e responsabilidades

O coordenador pode redistribuir agentes quando concluírem um pacote, mantendo até três implementadores simultâneos. Um slot liberado recebe o próximo pacote com contrato publicado. A ordem abaixo prioriza a entrega funcional, com possibilidade de começar os testes isolados de pacotes posteriores enquanto a integração anterior roda.

| Rodada | Pacotes em paralelo | Aceite integrado |
| --- | --- | --- |
| 1 | A, B, E | Atualização com dados anteriores, retomada, biblioteca e recomendação de fonte. |
| 2 | C, D, F | Faixas, controles, séries e fim de reprodução na mesma sessão do LibVLC. |
| 3 | G, H, I | Busca e perfis, restrições nas entradas do app, agendamento e reprodução offline. |
| 4 | J, K, L | Watch Next, pareamento e operações entre aparelhos. L começa com o transporte simulado e usa K na validação final. |

- A integração de **B** usa **A**. As preferências de **C** e **E** usam o perfil padrão do contrato até **H** entrar. **F** propõe preparações e **I** as admite pela fila. **G** usa as consultas de histórico e perfil de **A/H**. **J** consome progresso e restrições de **A/H**. **L** usa biblioteca, sessão, autorização e transporte de **A/H/K**. Manter autotestes de cada contribuição executáveis com dependências simuladas.
- Cada agente cria um commit por mudança revisável e entrega ao coordenador a revisão, arquivos tocados, comandos com saída e códigos de retorno, fixtures, resultados por plataforma e pendências. Se um teste falhar, reproduzir, corrigir e rerodar o cenário antes de entregar. Se faltar hardware, entregar a validação automatizada, o comando e a jornada física que faltam. Um segundo agente revisa o diff e repete ao menos o teste crítico em outra worktree.
- O coordenador integra por pacote, liga a interface real e resolve conflitos nos pontos compartilhados. Reexecuta os testes tocados em cada integração. Faz uma matriz completa por rodada e no candidato final. Uma falha de integração gera correção no pacote responsável e nova validação. Pacotes utilizáveis podem ser integrados enquanto a próxima rodada está em andamento. Recursos cuja jornada de release dependa de suporte de plataforma ou da proteção de perfil só são habilitados após a respectiva validação.

### Ordem de serviço para o agente

> Implemente somente o pacote atribuído deste Plano 3 na worktree e revisão informadas. Use os contratos publicados e registre os pontos em que o coordenador precisa ligar seu código. Implemente os testes unitários, de contrato e de plataforma indicados. Execute os testes do pacote com fixtures próprios ou sintéticos. Corrija falhas reproduzíveis e entregue o commit acompanhado dos resultados e de qualquer validação física pendente.

## Comandos e matriz de aceite

Rodar os testes de módulo que o pacote toca. Para instrumentação, selecionar um emulador móvel e um Android TV do servidor e usar serial explícito. Reaproveitar a abordagem de [testes isolados de Settings](../scripts/test-settings-emulators.sh) quando esse script estiver disponível no baseline. Em builds finalizados, testar instalação limpa e atualização sobre a versão de referência com dados de teste já gravados.

```bash
./gradlew :base:testDebugUnitTest :stream-torrent:testDebugUnitTest :shared:desktopTest
./gradlew :mobile:assembleDebug :mobile:assembleDebugAndroidTest :tv:assembleDebug :tv:assembleDebugAndroidTest
./gradlew :mobile:lintDebug :tv:lintDebug
./gradlew :torrent-engine:test :desktop:test
./gradlew :mobile:assembleOptimized
./gradlew -PtvAbi=armeabi-v7a :tv:assembleOptimized
```

Para executar um teste instrumentado, instalar os APKs de app e de teste no serial reservado e passar a classe para o runner AndroidJUnitRunner. Registrar classe, serial ou modelo, nível de API, ABI, variante e resumo de aprovação. Usar mídia sintética sem áudio, ou mídia de teste própria criada para verificar faixas, com endpoints locais controlados. Reusar o smoke de VLC Desktop e o fluxo Linux/Windows do CI. [Construção e validação](../README.md)

| Jornada | Verificação para fechar o plano |
| --- | --- |
| Atualização e continuidade | Atualizar sem limpar dados. Retomar filme e episódio, reiniciar um deles, concluir, remover da lista e reabrir após encerramento do processo. Conferir biblioteca, perfis, preferências e fila. |
| Player | Reproduzir arquivo local, torrent completo e torrent ativo. Testar faixas, legendas, busca, PiP móvel, retorno de foco na TV, pausa durante carregamento, autoplay cancelado e recuperação do trecho indisponível. Usar a matriz do Plano 1 para os cenários alterados. |
| Catálogo e controle parental | Buscar por texto e voz quando suportado, combinar filtros, verificar recomendações locais e confirmar que links, fila, launcher e comandos de outro aparelho respeitam o perfil infantil. |
| Offline e rede | Iniciar com rede disponível, finalizar download, desativar rede, reiniciar, abrir offline e validar limites de espaço e conexão medida. Repetir a troca de rede durante uma operação pareada. |
| Plataformas e desempenho | Emuladores móvel e TV nos testes funcionais, API 21 no smoke de compatibilidade, Mi Box ARMv7 para foco e reprodução, celular físico para PiP e pareamento, Linux e Windows para os fluxos desktop. Comparar primeiro quadro, perdas de quadros, resposta aos comandos e memória contra a linha de base. Aplicar os limiares do Plano 1 aos cenários equivalentes e corrigir regressões introduzidas pelo Plano 3. Rodar testes longos apenas nos cenários de estabilidade afetados. |

O plano fecha com builds identificados, testes por pacote, validação integrada de cada recurso aplicável e uma tabela de evidências por plataforma. Registrar reprovações, ambiente ausente e o impacto correspondente. Dar aceite à configuração que passou pelos testes com a variante distribuída.
