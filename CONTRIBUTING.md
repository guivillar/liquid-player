# Contributing to Liquid Player

Thanks for your interest! [Português abaixo](#contribuindo-português).

## Easiest ways to help

1. **Test it on your head unit** and open a
   [head unit report](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml),
   whether it worked or not. Android head units vary a lot, and real-device reports are the most
   valuable contribution.
2. **Report bugs** with the diagnostic report the app writes to the USB stick
   (Ferramentas → Diagnóstico).
3. **Pick an issue** labeled
   [`good first issue`](https://github.com/guivillar/liquid-player/labels/good%20first%20issue) or
   [`help wanted`](https://github.com/guivillar/liquid-player/labels/help%20wanted).

## Development setup

See [Build in the README](README.md#build). In short: `tools/baixar-ferramentas.sh`,
`tools/compilar-ffmpeg.sh`, then `./gradlew assembleDebug`. An Android 11 x86_64 emulator at
1280×480 / 160 dpi is the reference test environment. You don't need the signing key: debug
builds use the default Android debug key.

## Guidelines

- **Lossless first.** Changes to the audio path must keep decoding bit-exact. The Full test
  compares MD5s with Apple's decoder; run it for any decoder or format change.
- **Weak hardware.** Target 32-bit ARM with 2 GB RAM. Prefer Android Views over Compose, avoid
  new heavy dependencies, and keep memory and startup low.
- **Car use.** Big touch targets and readable text at 1280×480. Test at 160 and 240 dpi.
- **Don't claim what wasn't tested.** Say in the PR where it was tested (JVM, emulator, or which
  real head unit).
- Run `./gradlew test` before opening a PR. Code and commit messages may be in English or
  Portuguese.

By contributing, you agree that your contributions are licensed under the [MIT License](LICENSE).

---

## Contribuindo (português)

- **Testar na sua central** e abrir um
  [relato de central](https://github.com/guivillar/liquid-player/issues/new?template=head-unit-report.yml),
  tendo funcionado ou não, é a ajuda mais valiosa.
- Ao relatar um problema, anexe o relatório de **Ferramentas → Diagnóstico**.
- Issues com `good first issue` são um bom começo.
- Regras: decodificação sempre bit a bit (rode o Teste completo ao mexer no áudio), pensar em
  hardware fraco (ARM32, 2 GB) e em uso no carro (botões grandes), e dizer onde testou.
- Código e mensagens de commit podem ser em português ou inglês. Contribuições ficam sob a
  [licença MIT](LICENSE).
