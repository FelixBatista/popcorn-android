# Marcadores de reprodução

Para um vídeo local chamado `filme.mp4`, o player procura o arquivo opcional
`filme.mp4.markers.json` no mesmo diretório. A mesma regra se aplica ao arquivo
selecionado de um torrent quando o arquivo lateral já estiver disponível no aparelho.

O arquivo contém uma lista de marcadores em milissegundos.

```json
[
  {"kind":"INTRO","startMs":12000,"endMs":64000,"edition":"filme.mp4"},
  {"kind":"CREDITS","startMs":5300000,"endMs":5400000,"edition":"filme.mp4"}
]
```

O nome em `edition` precisa corresponder ao arquivo de vídeo. O botão aparece
durante o intervalo válido quando o player permite busca. Cada edição precisa
de seus próprios tempos. Entradas inválidas são ignoradas e arquivos maiores
que 64 KiB não são carregados.
