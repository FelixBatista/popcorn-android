# Revisão de Settings

Revisão da branch `feature/plan-1-performance-kmp` em 26 de dezembro de 2026.

## Alterações

- A lista móvel mede apenas a área visível e atualiza as linhas afetadas por uma preferência. Os diálogos de seleção recuperam a ação após a recriação da tela.
- A TV usa um seletor numérico para limites de velocidade. A versão anterior criava até 3.001 ações. Os textos e as caixas de seleção acompanham as alterações.
- As preferências reutilizam o acesso ao armazenamento e os valores decodificados. A localização automática só é resolvida quando necessária.
- A tela de Settings deixa de iniciar o serviço de torrent. Alterações dos limites são aplicadas à sessão existente quando ela está ativa.
- A qualidade padrão prioriza fontes disponíveis sem retirar escolhas manuais. O formato de pixel escolhido é enviado ao LibVLC.
- A opção sem legendas evita a busca automática. A verificação manual de atualizações informa quando não há configuração, quando falha ou quando a versão está atualizada.
- A seleção de armazenamento preserva volumes distintos com diretórios vazios. A TV permite escolher um volume e respeita a tela inicial de filmes ou séries.

## Testes

Passaram os testes unitários de `base`, `stream-torrent` e `shared`. Os 7 testes instrumentados móveis e os 4 testes de TV passaram em emuladores locais.

O script `scripts/test-settings-emulators.sh` exige uma porta ADB privada e dois identificadores `emulator-N`. Ele confirma `ro.kernel.qemu` antes de instalar os APKs de teste. Os APKs de depuração são atualizados nos emuladores indicados.

```bash
scripts/test-settings-emulators.sh <porta-adb-privada> <emulator-mobile> <emulator-tv>
```

## Medição de abertura

A comparação usa um emulador Android TV API 36 x86_64 e builds de depuração da revisão inicial e da revisão atual. Uma variante temporária expôs a Activity de Settings para medir `am start -W` diretamente. Cada rodada encerrou o processo antes da abertura fria e recriou a tarefa nas aberturas quentes.

| Mediana | Inicial | Atual |
| --- | ---: | ---: |
| Abertura fria, 3 rodadas | 1.179 ms | 1.156 ms |
| Abertura quente, 24 execuções | 97 ms | 88,5 ms |

Os [resultados brutos](../benchmarks/results/settings-tv-emulator/report.json) incluem as medidas individuais e os identificadores dos APKs.

As medidas incluem o primeiro quadro da Activity. A navegação pelo menu inicial e o desempenho em hardware físico não foram medidos. A variação entre as execuções limita conclusões sobre ganho de tempo.
