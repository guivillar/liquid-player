# Instalação e uso na central (versão 0.4.1)

## Instalar (por cima da versão anterior)

1. Copie `dist/LiquidPlayer-0.4.1-armeabi-v7a.apk` para o pendrive.
2. Na central, abra o pendrive num gerenciador de arquivos e toque no APK. Como a assinatura é a
   mesma das versões anteriores, ele atualiza o app sem apagar nada.
3. Se o Android pedir, permita "instalar apps desconhecidos" para o gerenciador de arquivos.
4. Abra o **Liquid Player**.

## Liberar o pendrive

Ao abrir pela primeira vez, o Android pergunta se o app pode acessar fotos e mídia: toque em
**Permitir**. Na versão 0.3.0 o app não pedia essa permissão, só "acesso a todos os arquivos";
no emulador, sem ela, o Android mostra as pastas do pendrive mas esconde as músicas, o mesmo
sintoma visto na central.

Se o pendrive não aparecer, a tela mostra os passos:

1. **Permitir acesso**: pede a permissão de leitura e, em seguida, abre "Acesso a todos os
   arquivos". Ative para o Liquid Player e volte ao app.
2. **Escolher pendrive**: abre o seletor de pastas do Android. Escolha o pendrive, toque em
   **Usar esta pasta** e depois em **Permitir**. Esse caminho funciona mesmo quando a central
   bloqueia o acesso direto. Se o seletor disser que não é possível usar a raiz do pendrive, anote
   e me avise (é uma regra do Android 11 para cartões de memória).
3. **Diagnóstico**: grava `LiquidPlayer-diagnostico-….txt` no pendrive ou, se não der, em
   **Download** na memória interna. Copie o arquivo para o pendrive com o gerenciador de arquivos
   e traga ao Mac.

Em **Ferramentas → Formas de leitura encontradas**, o app lista cada forma de ler o pendrive e se
ela funcionou (● em uso, ○ disponível, ✕ falhou, com o motivo). Tocar numa forma disponível passa a
usá-la.

## Usar

- **Playlists**: as playlists `.m3u`/`.m3u8` da raiz do pendrive (e de uma pasta `Playlists`).
  Tocar numa playlist mostra as músicas; as que não estiverem no pendrive aparecem apagadas.
  **Tocar** e **Aleatório** tocam a lista inteira; tocar numa música começa por ela.
- **Pastas**: navegação pelas pastas do pendrive; a seta volta uma pasta.
- Ao tocar uma música abre o **player em tela cheia**, sem as barras do Android (deslizar da
  borda mostra as barras por alguns segundos). A seta no alto volta para a tela inicial.
- Na tela inicial, a barra de baixo mostra a música atual; toque nela para voltar ao player.
- A música continua tocando com o app em segundo plano (por exemplo, com o GPS na frente), com
  notificação e controles do Android.
- O app guarda a fila e a posição: ao religar a central, a última música aparece pausada, no
  ponto em que parou.

## Teste completo (relatório técnico)

Em **Ferramentas → Teste completo**. O teste lê todas as músicas, decodifica um arquivo de cada
formato por inteiro (o de 24/192 é o mais demorado), toca trechos de cada um e grava
`LiquidPlayer-relatorio-….txt` no pendrive (ou em Download). A música que estiver tocando é
pausada durante o teste. Pode levar de 5 a 20 minutos.

No Mac, a conferência dos MD5 com o decodificador da Apple é:

```bash
tools/referencia-alac.py --compara /Volumes/MUSICAS/LiquidPlayer-relatorio-XXXX.txt /Volumes/MUSICAS
```

## Compilar a partir do código-fonte (Mac)

```bash
tools/baixar-ferramentas.sh            # JDK 21 + Android command-line tools (uma vez)
tools/compilar-ffmpeg.sh               # FFmpeg ALAC/AAC para armeabi-v7a e x86_64 (uma vez)
./gradlew assembleRelease              # APK em app/build/outputs/apk/release/
./gradlew test                         # testes no Mac
MUSIC_SAMPLES=/Volumes/MUSICAS ./gradlew :core-metadata:test --rerun-tasks   # leitor MP4 x músicas reais
PLAYLISTS_DIR=/Volumes/MUSICAS ./gradlew :core-playlist:test --rerun-tasks   # playlists reais do pendrive
```

O SDK fica em `~/Library/Android/sdk` (`local.properties`, fora do git). Pacotes usados:
`platforms;android-36`, `build-tools;36.0.0`, `ndk;27.3.13750724`, `cmake;3.22.1`.
