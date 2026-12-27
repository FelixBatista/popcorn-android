# Reprodução automática

O motor compartilhado estima a resolução com base na tela, na conexão, na memória, no armazenamento e nos decodificadores conhecidos. A seleção automática combina essa estimativa com a disponibilidade e o áudio anunciado de cada torrent.

## Como a escolha funciona

- A tabela inicial em `AdaptivePlayback.kt` usa 360p, 480p, 720p, 1080p, 1440p (2K), 2160p e 4320p. Os valores de referência são para SDR a 30 fps e precisam de calibração em aparelhos reais.
- A estimativa usa 70% da velocidade medida e considera tela, memória, cache e decodificador. Sem medição de rede, o teto provisório é 720p.
- A escolha automática começa pela maior resolução elegível dentro do teto estimado. Nessa resolução, prefere o áudio solicitado e escolhe a fonte com mais seeders nesse idioma. Se faltar o idioma, escolhe a fonte mais disponível na mesma resolução. Ao descer de resolução, procura o idioma novamente. A fonte precisa ter pelo menos 20 seeders conhecidos. Legendas e indícios de idioma não confirmam faixas de áudio.
- O motor considera o bitrate informado, estimado por tamanho e duração ou pela tabela de referência. Limites conhecidos de decodificação e armazenamento impedem a seleção. Uma resolução manual acima da capacidade estimada pode ser escolhida quando tecnicamente compatível.
- A lista de versões aparece em ordem decrescente de seeders, incluindo fontes de baixa disponibilidade para escolha manual. Fontes sem contagem conhecida ficam no fim. Sem uma fonte suficientemente disponível, o automático não inicia a reprodução. Contagens de fontes diferentes não são somadas.
- Em uma falha recuperável antes da reprodução, o automático pode tentar até três fontes. Uma tentativa é reservada para uma resolução inferior elegível quando as primeiras fontes são da mesma resolução. A escolha explícita de uma versão permanece selecionada. Uma resolução fixa restringe as fontes à resolução escolhida.
- O teto exibido na tela inicial independe de um título. A resolução automática do título também depende das fontes retornadas pelo provedor. O valor pode mudar quando as fontes chegam.
- O seletor mantém o ícone de informação no automático. Uma escolha manual acima da capacidade estimada mostra um ícone amarelo. A explicação abre ao pressioná-lo.

## Medição e privacidade

A medição HTTP é pequena e aproximada. O teste não garante a velocidade de um torrent. A rede entre o navegador e o servidor local é medida separadamente da conexão do servidor com a internet. Dados que o sistema ou o navegador não expõem permanecem desconhecidos. Uma tela ou um codec anunciado também não confirma aceleração por hardware.

O teste externo usa o endpoint HTTPS de download da Cloudflare, com até quatro amostras de 256 KiB no Android e orçamento aproximado de 1,5 segundo. No navegador, são feitas até três amostras. O resultado é reutilizado por 15 minutos. Após uma falha, o Android repete a medição com intervalos crescentes. A Cloudflare recebe o endereço IP da conexão que realiza o teste. A opção de medição automática pode ser desativada nas configurações. No servidor web, `PLAYBACK_SPEED_TEST=off` desativa a medição externa para todos os clientes. A medição local entre navegador e servidor pode continuar quando solicitada.

A referência do endpoint está em [Cloudflare Network Quality](https://developers.cloudflare.com/network-quality/reference/measurement-endpoints/). O teste não envia identificadores de hardware ou informações do catálogo.

## Verificação

Execute os testes compartilhados, do servidor e do desktop com `./gradlew :shared:desktopTest :web-server:test :desktop:test`. Os testes de integração web usam mídia sintética local e podem ser executados com `python3 -m unittest discover -s web/tests -v`. Os testes JavaScript estão em `web/tests` e usam o executor nativo do Node.

A validação em aparelhos físicos e a calibração com redes e codecs reais continuam necessárias.
