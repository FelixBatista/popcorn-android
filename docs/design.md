# Design da interface web

A interface adapta o visual do serviço web do Popcorn Time ao celular, à TV e ao desktop. A referência é a interface em `web/client`, conferida no serviço local. Os arquivos da web estavam no workspace da branch de dropdowns e ainda não faziam parte dos commits publicados.

## Aparência

- Fundo `#10131D`, navegação `#151927`, superfícies `#1B2030` e painéis elevados `#22283A`.
- Texto `#F1F3FB`, texto secundário `#A3ACC2`, realce `#9AAFFF` e seleção `#303C67`.
- O destaque usa a arte azul da web, com arcos e pontos de luz, pôster vertical e ações arredondadas.
- O catálogo apresenta pôsteres verticais com títulos e metadados abaixo. A TV mantém foco visível e as áreas de retomada mostram o progresso quando disponível.

## Recursos visuais

Os SVGs do destaque e da marca estão em `docs/design-assets`. Os PNGs usados nas interfaces são gerados com `python3 scripts/render-web-design-assets.py`, que requer Cairo e librsvg apenas para regeneração.

## Navegação e funcionalidades

A apresentação usa os dados e ações do aplicativo existente. Catálogo, busca, perfis, biblioteca, downloads, seleção de fontes e controles de reprodução mantêm seus contratos e regras de acesso. A TV conserva navegação por controle remoto e o celular por toque.

Os efeitos de vidro usam cor translúcida e bordas para funcionar também em versões antigas do Android. O desfoque do fundo depende da plataforma e não é necessário para ler os controles.

## Atualização de uma instalação de teste na TV

A variante otimizada usa o sufixo `.dev` por padrão. Para atualizar uma instalação de teste com o sufixo `.dev.quality`, compile com o mesmo identificador e a mesma chave de assinatura usada na instalação.

```bash
./gradlew -PtvAbi=armeabi-v7a -PtvOptimizedApplicationIdSuffix=.dev.quality :tv:assembleOptimized
adb -s SERIAL install --no-incremental --no-streaming -r tv/build/outputs/apk/optimized/tv-optimized.apk
```

O Android exige que o certificado corresponda ao da instalação existente. A opção `-r` mantém os dados do aplicativo.
