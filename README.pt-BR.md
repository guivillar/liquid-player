# Liquid Player

[English](README.md) · [Baixar o APK](https://github.com/guivillar/liquid-player/releases/latest) · [Relatar sua central](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml)

Player de música para central multimídia Android genérica (Android 11, ARM32, tela 1280×480),
focado em ALAC (16/44,1 até 24/192) decodificado sem perdas pelo FFmpeg, com as músicas e
playlists M3U/M3U8 num pendrive.

- Instalação e uso na central: [docs/INSTALACAO.md](docs/INSTALACAO.md)
- Decisões técnicas: [docs/ARQUITETURA.md](docs/ARQUITETURA.md)
- Resultados de testes: [docs/ETAPA3-RELATORIO.md](docs/ETAPA3-RELATORIO.md) e
  [docs/VERSAO-0.4.0.md](docs/VERSAO-0.4.0.md)
- APKs prontos: aba **Releases** do repositório.
- Testou em outra central? [Conte como foi](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml), tendo funcionado ou não.
- Quer contribuir? Veja [CONTRIBUTING.md](CONTRIBUTING.md).

## Compilar

Os scripts em `tools/` baixam o JDK e as ferramentas do Android e compilam o FFmpeg. Nada disso fica no
repositório:

```bash
tools/baixar-ferramentas.sh
tools/compilar-ffmpeg.sh
./gradlew assembleRelease
```

### Assinatura

A chave que assina os APKs da central **não fica no repositório**. Para gerar um APK que instala
por cima das versões já instaladas (sem perder permissões nem a fila salva), crie
`keystore.properties` na raiz, ignorado pelo Git:

```properties
storeFile=keystore/liquidplayer.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

Sem esse arquivo o projeto compila do mesmo jeito: o debug usa a chave de debug padrão do Android e
o release sai sem assinatura.

## Licença

O código do Liquid Player está sob a [licença MIT](LICENSE).

Partes de terceiros mantêm as próprias licenças:

- `decoder-ffmpeg/`: código do [androidx/media](https://github.com/androidx/media) 1.11.1,
  licença Apache 2.0 (o aviso original está no topo de cada arquivo).
- **FFmpeg**: não fica no repositório; `tools/compilar-ffmpeg.sh` baixa e compila só os
  decodificadores ALAC e AAC, sem as opções GPL e não livres, ou seja, sob a
  [LGPL 2.1 ou posterior](https://www.ffmpeg.org/legal.html). Os APKs das Releases incluem essa
  biblioteca; o código-fonte e o script para recompilá-la estão aqui e no site do FFmpeg.
