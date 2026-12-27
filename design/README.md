# Identidade visual compartilhada

A web é a referência visual para Android, Android TV e desktop. As plataformas usam a mesma paleta e as mesmas regras de resolução. A navegação se adapta ao toque, ao controle remoto e à janela de desktop.

## Cores

Edite `design/streaming-tokens.json` para alterar as cores. Os valores usam a ordem ARGB com oito dígitos hexadecimais. Gere as definições da web, do Android e do Compose com

```bash
python3 scripts/sync-streaming-tokens.py
python3 scripts/sync-streaming-tokens.py --check
```

Os arquivos gerados são versionados. O modo `--check` verifica se as definições estão sincronizadas.

## Reprodução

`StreamingResolution` interpreta os nomes das resoluções em código Kotlin comum. A API web usa os mesmos valores que os seletores nativos. A seleção automática nativa usa `SourceSelectionPolicy` e as informações disponíveis no dispositivo. O navegador também considera a compatibilidade provável do formato e do codec.

Os componentes Compose reutilizáveis ficam em `shared-ui`. Os recursos visuais Android ficam em `base`, disponíveis ao celular e à TV. Os controles nativos preservam o comportamento de foco e acessibilidade de cada plataforma.

## Validação

```bash
python3 scripts/sync-streaming-tokens.py --check
./gradlew :shared:desktopTest :desktop:test :web-server:build :mobile:assembleDebug :tv:assembleDebug
```
