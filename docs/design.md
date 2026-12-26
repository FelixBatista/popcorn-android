# Design Cinema

A interface usa a proposta Cinema como base visual, com painéis translúcidos inspirados em glassmorphism. A identidade Popcorn Time permanece nas marcas e nos nomes de navegação existentes.

## Aparência

- Fundo quase preto `#0B0D12`, superfícies `#171C25` e painéis de vidro `#263344` com transparência.
- Texto e ação principal `#F5F7FA`, texto secundário `#B9C4D3` e realce `#BDEBFF`.
- Arte horizontal no destaque, com gradientes para manter títulos e ações legíveis. Quando o catálogo não oferece arte horizontal, a interface usa a imagem disponível.
- Cartões arredondados, foco visível na TV e indicadores de progresso nas áreas de retomada.

## Navegação e funcionalidades

A apresentação usa os dados e ações do aplicativo existente. Catálogo, busca, perfis, biblioteca, downloads, seleção de fontes e controles de reprodução mantêm seus contratos e regras de acesso. A TV conserva navegação por controle remoto e o celular por toque.

Os efeitos de vidro usam cor translúcida e bordas para funcionar também em versões antigas do Android. O desfoque do fundo depende da plataforma e não é necessário para ler os controles.

## Atualização de uma instalação de teste na TV

A variante otimizada usa o sufixo `.dev` por padrão. Para atualizar uma instalação de teste com o sufixo `.dev.quality`, compile com o mesmo identificador e a mesma chave de assinatura usada na instalação.

```bash
./gradlew -PtvAbi=armeabi-v7a -PtvOptimizedApplicationIdSuffix=.dev.quality :tv:assembleOptimized
adb -s SERIAL install -r tv/build/outputs/apk/optimized/tv-optimized.apk
```

O Android exige que o certificado corresponda ao da instalação existente. A opção `-r` mantém os dados do aplicativo.
