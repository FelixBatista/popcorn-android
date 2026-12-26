# Plano 0 e arquitetura multiplataforma

## Escopo

A base principal, as integrações Android e os testes próprios foram migrados para Kotlin. Kotlin Multiplatform compartilha regras entre Android e desktop. Android e Android TV preservam as views e a navegação específicas de cada plataforma. A interface desktop usa Compose Multiplatform. Os componentes de terceiros incorporados mantêm seus arquivos e avisos de licença.

## Arquitetura

| Módulo | Responsabilidade |
| --- | --- |
| `shared` | Modelos e codecs de catálogo, URLs, seleção de arquivos, intervalos HTTP, buffer e política de retomada. |
| `shared-ui` | Componentes Compose compartilháveis e integração com views Android. |
| `base` | Integrações Android, provedores, VLC, persistência, serviços e transmissão para dispositivos. |
| `mobile` e `tv` | Interfaces Android para toque e controle remoto, com ciclo de vida específico de cada plataforma. |
| `stream-torrent` e `stream-server` | Sessão libtorrent Android, leitura de peças verificadas e servidor HTTP local. |
| `torrent-engine` | Sessão libtorrent desktop e servidor HTTP restrito ao loopback. |
| `desktop` | Aplicativo Compose para Linux e Windows, reprodução VLC e fila persistente. |

Os adaptadores Android preservam os identificadores de aplicativo, formatos parcelados e preferências existentes. O compartilhamento de código usa contratos e políticas portáveis. As integrações que dependem do sistema permanecem nos respectivos módulos.

## Reprodução e dados

O motor disponibiliza somente o prefixo contíguo de peças verificadas. O servidor aceita intervalos HTTP simples e responde com 416 a intervalos inválidos. Os controles de reprodução usam comandos explícitos para evitar inversões ao pausar e retomar rapidamente. A retomada é salva por título com frequência limitada.

A limpeza do cache Android exige um marcador criado pelo aplicativo. Diretórios antigos sem marcador são preservados. Os arquivos de download continuam sob controle do usuário.

## Construção e validação

Os comandos de compilação estão no [README](../README.md). Os testes comuns cobrem codecs, caminhos, intervalos, buffer e retomada. Os testes Android cobrem a biblioteca nativa, a fila, preferências legadas, parcelas, telas, torrent local e reprodução VLC com um vídeo sintético sem áudio. O teste VLC desktop pode ser habilitado com `PLAN0_VLC_SMOKE=1` em uma sessão gráfica ou Xvfb com VLC 3 instalado.

A validação local incluiu emuladores Android e Android TV x86_64, reprodução com pausa e retomada, testes de controles direcionais, pacote Debian, abertura da janela empacotada e reprodução VLC no Linux. Os testes de Windows e MSI estão configurados no CI. A validação em Windows e em hardware ARM físico ainda exige esses ambientes. Transmissão e VPN dependem de dispositivos e serviços externos e precisam de validação específica.

## Compatibilidade e manutenção

O mínimo Android é API 21. As bibliotecas JNI incluem ARM de 32 e 64 bits, x86 e x86_64. Consulte [native/android/README.md](../native/android/README.md) para reconstrução e integridade.

O código de terceiros, incluindo o servidor NanoHTTPD, os formatos de legenda, extensões de Leanback e Connect SDK, conserva suas licenças. A interface Android ainda utiliza componentes legados como Leanback e ViewPager. A atualização desses componentes pode ocorrer de forma incremental.

Jackson permanece fixado em 2.13.5 para compatibilidade Android API 21. Os caminhos novos de catálogo limitam tamanho e profundidade de JSON. A atualização do parser exige revisão da compatibilidade com Android 21 a 25.
