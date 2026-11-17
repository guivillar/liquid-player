# Instalação e teste na central (Etapa 3)

## Instalar

1. Copie `dist/LiquidPlayer-0.3.0-etapa3-armeabi-v7a.apk` para o pendrive.
2. Na central, abra o pendrive num gerenciador de arquivos e toque no APK.
3. Se o Android pedir, permita "instalar apps desconhecidos" para o gerenciador de arquivos.
4. Abra o **Liquid Player**.

## Liberar o acesso às músicas

Toque em **Permitir** e ative **Acesso a todos os arquivos** para o Liquid Player; depois volte
ao app. Se a central não abrir essa tela, anote a mensagem que aparece na área de texto.

## Teste rápido (ouvindo)

1. **Volumes** → escolha o pendrive → navegue até um álbum → toque numa música.
2. Use a barra de progresso, ⏪ / ⏩ (10 s), anterior e próxima.
3. A linha "Decodificador / Saída" mostra se quem está tocando é o sistema ou o FFmpeg, e com que
   taxa o áudio é entregue ao Android.
4. **Dec.: Automático** alterna para **Dec.: FFmpeg** (força o FFmpeg), para comparar.

## Teste completo (gera o relatório)

1. (Opcional) A central não tem botões no volante. Se tiver botões físicos ou botão giratório no
   próprio painel, aperte cada um uma vez com o app aberto; cada tecla recebida aparece na área
   de texto e entra no relatório.
2. Navegue até a **raiz do pendrive** e toque em **Teste completo**. Ele lê todas as músicas,
   decodifica um arquivo de cada formato por inteiro (o de 24/192 é o mais demorado) e toca
   trechos de cada um. Pode levar de 5 a 20 minutos; o andamento aparece na tela.
3. Ao final aparece "Relatório gravado em: …". O arquivo `LiquidPlayer-relatorio-….txt` fica na
   raiz do pendrive. Se a central não permitir gravar no pendrive, o app mostra o caminho
   alternativo na memória interna; copie-o para o pendrive com um gerenciador de arquivos.
4. Traga o pendrive ao Mac. A conferência dos MD5 com o decodificador da Apple é:

```bash
tools/referencia-alac.py --compara /Volumes/MUSICAS/LiquidPlayer-relatorio-XXXX.txt /Volumes/MUSICAS
```

## Compilar a partir do código-fonte (Mac)

```bash
tools/baixar-ferramentas.sh            # JDK 21 + Android command-line tools (uma vez)
tools/compilar-ffmpeg.sh               # FFmpeg ALAC/AAC para armeabi-v7a e x86_64 (uma vez)
./gradlew assembleRelease              # APK em app/build/outputs/apk/release/
./gradlew test                         # testes no Mac
MUSIC_SAMPLES=/Volumes/MUSICAS ./gradlew :core-metadata:test --rerun-tasks   # contra músicas reais
```

O SDK fica em `~/Library/Android/sdk` (`local.properties`, fora do git). Pacotes usados:
`platforms;android-36`, `build-tools;36.0.0`, `ndk;27.3.13750724`, `cmake;3.22.1`.
