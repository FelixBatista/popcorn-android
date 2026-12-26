# Bibliotecas JNI Android

Os arquivos em `lib/` foram construídos com libtorrent4j 2.1.0-39, NDK r27c, Boost 1.90.0 e OpenSSL 3.5.5. A versão publicada da biblioteca Android exige uma API maior. Esta compilação usa API 21 e alinhamento ELF de 16 KiB para as quatro arquiteturas incluídas.

O código de origem do libtorrent4j está fixado no commit `da7d2403f06a0939bc2c51a88e67a6c4a85512ef` do [repositório upstream](https://github.com/aldenml/libtorrent4j/tree/da7d2403f06a0939bc2c51a88e67a6c4a85512ef). O script obtém também os submódulos nas revisões desse commit. `prepare.py` adapta a compilação paralela por ABI e as declarações de E/S disponíveis no Android de 32 bits.

## Reconstrução

Use Linux x86_64 com Git, curl, unzip, tar, Perl, Python 3, CMake 3.28 ou posterior, make e compilador C++. A compilação baixa vários gigabytes e precisa de espaço adicional para os objetos intermediários.

```bash
WORK_DIR=/caminho/com/espaco JOBS_PER_ARCH=3 ./native/android/build.sh
```

É possível definir `OUTPUT_DIR` para gerar os binários em uma pasta de revisão. Depois de conferir os binários e as licenças, atualize `SHA256SUMS` a partir de `native/android` e execute os testes instrumentados.

```bash
cd native/android
sha256sum lib/*/libtorrent4j.so > SHA256SUMS
sha256sum --check SHA256SUMS
```

O Gradle verifica essas somas antes de compilar Android. As licenças das dependências nativas estão em `licenses/`. A redistribuição deve preservar os avisos e cumprir as obrigações de disponibilização do código-fonte aplicáveis.
