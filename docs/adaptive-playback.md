# Reprodução automática

O motor compartilhado escolhe a resolução com base na tela, na conexão, na memória, no armazenamento e nos decodificadores conhecidos. A disponibilidade de um torrent é medida pelo número de seeders informado pelo provedor. Resolução e disponibilidade são sinais independentes.

## Como a escolha funciona

- A tabela inicial em `AdaptivePlayback.kt` usa 360p, 480p, 720p, 1080p, 1440p (2K), 2160p e 4320p. Os valores de referência são para SDR a 30 fps e precisam de calibração em aparelhos reais.
- A velocidade útil para a decisão usa 70% da medição. O teto também respeita os limites conhecidos da tela, memória, cache e decodificador. Sem medição de rede, o teto provisório é 720p.
- A escolha automática procura fontes com pelo menos 20 seeders. A ordem de idioma é o preferido, inglês e idioma original. Dentro de cada idioma, prefere a maior resolução dentro do teto e, em seguida, mais seeders. Faixas declaradas têm prioridade sobre indícios do nome. Legendas não contam como áudio.
- Sem uma fonte suficientemente disponível, o motor identifica a disponibilidade baixa ou desconhecida e ordena as alternativas. Contagens de fontes diferentes não são somadas. Uma escolha manual mantém a resolução escolhida e respeita incompatibilidades comprovadas.
- O teto exibido na tela inicial independe de um título. A resolução automática do título também depende das fontes retornadas pelo provedor. O valor pode mudar quando as fontes chegam.

## Medição e privacidade

A medição HTTP é pequena e aproximada. O teste não garante a velocidade de um torrent. A rede entre o navegador e o servidor local é medida separadamente da conexão do servidor com a internet. Dados que o sistema ou o navegador não expõem permanecem desconhecidos. Uma tela ou um codec anunciado também não confirma aceleração por hardware.

O teste externo usa o endpoint HTTPS de download da Cloudflare, com até quatro amostras de 256 KiB no Android e orçamento aproximado de 1,5 segundo. No navegador, são feitas até três amostras. O resultado é reutilizado por 15 minutos. Após uma falha, o Android repete a medição com intervalos crescentes. A Cloudflare recebe o endereço IP da conexão que realiza o teste. A opção de medição automática pode ser desativada nas configurações. No servidor web, `PLAYBACK_SPEED_TEST=off` desativa a medição externa para todos os clientes. A medição local entre navegador e servidor pode continuar quando solicitada.

A referência do endpoint está em [Cloudflare Network Quality](https://developers.cloudflare.com/network-quality/reference/measurement-endpoints/). O teste não envia identificadores de hardware ou informações do catálogo.

## Verificação

Execute os testes compartilhados, do servidor e do desktop com `./gradlew :shared:desktopTest :web-server:test :desktop:test`. Os testes de integração web usam mídia sintética local e podem ser executados com `python3 -m unittest discover -s web/tests -v`. Os testes JavaScript estão em `web/tests` e usam o executor nativo do Node.

A validação em aparelhos físicos e a calibração com redes e codecs reais continuam necessárias.
