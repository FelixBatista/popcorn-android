# Plano de seleção adaptativa de resolução

## Comportamento proposto

Em **Automática**, o app escolhe a maior resolução viável, tenta preservar o áudio preferido naquela resolução e usa a quantidade de seeders para escolher entre versões equivalentes. O seletor mostra a recomendação, por exemplo **Automática · 1080p**. O ⓘ explica a escolha quando acionado. O resumo pode mostrar o áudio anunciado e a disponibilidade da versão.

Ao escolher manualmente uma resolução acima da estimativa de capacidade, o **triângulo amarelo** ocupa a mesma posição do ⓘ. Só ao pressioná-lo aparece a explicação no diálogo existente. O diálogo pode dizer “Você escolheu 4K. A estimativa para este aparelho e conexão é de até 1080p. A reprodução pode apresentar pausas.” A escolha continua disponível quando a fonte é tecnicamente compatível.

A referência do aviso é o teto estimado do aparelho e da rede. Se o app recomenda 720p porque faltam boas fontes em 1080p, uma escolha manual em 1080p dentro do teto continua com o ⓘ normal. Reavaliar o ícone ao trocar seleção, episódio ou estimativa, inclusive ao restaurar uma escolha manual salva. Uma estimativa provisória de 720p por ausência de medição, por si só, mantém o ⓘ normal. Quando houver uma limitação concreta, a mensagem detalha o motivo. Uma falha que impeça a reprodução mantém o feedback de erro no momento da ação.

## Ordem da seleção automática

1. **Filtrar versões elegíveis.** Exigir pelo menos **20 seeders conhecidos por versão**, o mínimo atual. Usar o teto adaptativo já estimado pelo motor e os limites de decodificação e espaço. Quando houver medição de rede, comparar a taxa disponível com o bitrate informado, estimado por tamanho e duração ou, na falta desses dados, com a referência já usada pelo motor. Enquanto a medição de rede estiver indisponível, partir do teto provisório atual de 720p, sujeito aos demais limites. Versões acima do teto ou cuja resolução continue desconhecida ficam disponíveis para escolha explícita, conforme sua compatibilidade técnica.
2. **Começar na maior resolução elegível.** Dentro dessa resolução, escolher a versão com mais seeders que anuncie o áudio preferido. Buscar primeiro a variante solicitada, como `pt-BR`, e depois a mesma língua em outra variante. Uma versão multilíngue participa se tiver a faixa desejada. Indícios de idioma e legendas ficam fora da correspondência de áudio anunciado.
3. **Flexibilizar o áudio antes da resolução.** Se faltar uma versão elegível no idioma preferido, escolher a de maior disponibilidade naquela mesma resolução. Em empate de seeders, favorecer primeiro um indício do idioma preferido, depois o idioma original anunciado e por fim usar a identidade estável da versão. O app apresenta o áudio disponível ou desconhecido e guarda a preferência original para as próximas reproduções.
4. **Descer um degrau quando necessário.** Se o patamar não tiver uma fonte elegível, repetir a busca de idioma na próxima resolução abaixo. Se faltarem opções em todos os patamares, o seletor fica em **Automática** e o ⓘ pode explicar a disponibilidade. Ao pressionar **Assistir**, oferecer **Outras versões** e **Tentar novamente**. A decisão de abrir uma fonte abaixo do piso ou acima do teto fica com o usuário.

Exemplo com teto de 1080p, áudio preferido `pt-BR` e capacidade técnica para todas as versões da tabela.

| Fontes do catálogo | Primeira tentativa |
| --- | --- |
| 1080p PT-BR com 35 seeders, 1080p EN com 300, 720p PT-BR com 800 | **1080p PT-BR** |
| A versão 1080p PT-BR cai para 19 seeders, com as outras duas disponíveis | **1080p EN** |
| A versão 1080p EN também cai para 19 seeders | **720p PT-BR** |
| 4K com 900 seeders é a única versão com disponibilidade suficiente | **Outras versões** ao tentar assistir |

## Da recomendação ao primeiro quadro

- Com as mesmas fontes e preferências, usar a mesma decisão para preencher o seletor, escolher a primeira fonte do botão **Assistir** e montar a fila de recuperação. O cliente web segue a ordem que o motor devolver.
- Manter até três tentativas antes de iniciar. Diante de uma falha recuperável, tentar outra versão elegível na mesma resolução. Quando houver um degrau inferior viável, reservar a última tentativa para a melhor opção desse degrau. Em caso de incompatibilidade identificada, pular as versões afetadas pelo mesmo problema. Mostrar a resolução da tentativa atual no carregamento e manter a troca limitada à preparação.
- Uma **resolução manual** fixa o patamar das tentativas de **Assistir**. Uma **versão escolhida explicitamente** é a única a ser tentada e pode ter poucos seeders ou contagem desconhecida. Aplicar os limites técnicos também à versão manual.

## Implementação

A tela da captura corresponde à linha de `origin/development` no commit `a2784622`, disponível nos checkouts `popcorn-time-seed-first` e `popcorn-time-adaptive-playback`. Nessa base, o motor calcula o teto e ainda escolhe pelo maior número de seeders entre as fontes aceitas. A web reordena as tentativas por seeders e exibe o alerta mesmo no automático.

1. **Motor compartilhado.** Aplicar os filtros e a ordem por resolução, idioma e seeders em `shared/src/commonMain/kotlin/org/popcorntime/shared/AdaptivePlayback.kt`. Reusar o piso e os critérios de bitrate de `StreamingDiscovery.kt`. Expor a fila de tentativas elegíveis e a compatibilidade das escolhas explícitas como informações distintas, pois uma versão manual pode ter menos de 20 seeders.
2. **Integração da reprodução.** Carregar a fila em `web/server/src/main/kotlin/org/popcorntime/web/AdaptiveWeb.kt` e consumi-la em `web/client/app.js`. Revisar os limites de fontes em `Providers.kt` com um catálogo que exceda o corte atual. Preservar candidatos por resolução e áudio quando o corte global por seeders eliminar uma opção que venceria pela nova regra. Usar a mesma política nas entradas nativas que já chamam o motor, incluindo reintentos onde o app os oferece.
3. **Interface.** Em `web/client/app.js`, substituir o parágrafo de risco pelo botão condicional no seletor e atualizar o texto do ⓘ. Reaproveitar o diálogo, nome acessível e retorno de foco. Conferir o rótulo completo em tela estreita e aplicar a mesma regra nos seletores adaptativos de Android, TV e desktop. Atualizar a descrição da política em `docs/adaptive-playback.md` e `web/README.md` na implementação.

## Critérios de aceite

- O motor passa pela sequência da tabela e distingue 19, 20 e contagem desconhecida. Também cobre áudio regional, multilíngue, sugerido e desconhecido, rede sem medição, fonte conhecida acima do teto, bitrate alto, espaço insuficiente e versões duplicadas.
- Com fontes e perfil estáveis, a fonte do resumo é a primeira em **Assistir**. Uma falha recuperável exercita a versão alternativa e a redução de resolução. Um erro global ou cancelamento encerra a tentativa. Com resolução manual, todas as tentativas ficam naquela resolução. Com versão explícita, só ela é tentada.
- A tela estreita preserva a leitura de **Automática · 1080p** sem parágrafo amarelo. Uma escolha manual acima do teto mostra só o triângulo até o toque. Fechar o diálogo devolve o foco. Voltar ao automático ou trocar de episódio atualiza o ícone de acordo com a nova seleção.
- Reusar `AdaptivePlaybackTest.kt`, os testes JavaScript em `web/tests/stream-selection.test.cjs`, a integração de `/api/adaptive` em `web/tests/test_api.py` e o teste de navegador em `scripts/web-browser-smoke.py`, com mídia sintética. Validar também os seletores nativos que consomem a política compartilhada.
