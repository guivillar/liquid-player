# Versão 0.4.0: acesso ao pendrive, tela inicial e player em tela cheia

> **0.4.1 (17/11/2026):** depois do teste na central, botões e áreas de toque maiores para uso no
> carro. Player: controles de 96 dp e play de 124 dp (em 160 dpi). Barra de busca mais alta, com o
> tempo dos dois lados. Menu lateral, linhas das listas, mini player e botões "Tocar"/"Aleatório"
> também ficaram maiores. Conferido no emulador em 160 e 240 dpi; ainda não testado na central.

Data: 17/11/2026. APK: `dist/LiquidPlayer-0.4.0-armeabi-v7a.apk` (5,0 MB, somente ARM32).

## Por que a 0.3.0 não mostrava as músicas na central

A central gravou no pendrive as pastas `Android/data` do AIMP e de outros apps, o que só acontece
quando o Android trata o pendrive como volume visível aos apps (`/storage/XXXX-XXXX`). O volume
estava lá; faltava permissão para ler os arquivos. A 0.3.0 pedia só "acesso a todos os arquivos" e
nunca a permissão de leitura comum (READ_EXTERNAL_STORAGE).

No emulador (Android 11, pendrive virtual FAT32), sem a permissão de leitura o Android mostra as
pastas e esconde todos os arquivos. Isso reproduz o sintoma relatado. A causa exata na central
só será confirmada pelo relatório de diagnóstico.

## O que mudou

**Leitura do pendrive por três caminhos.** O app testa cada um e usa o que funcionar:

1. **Acesso direto** (`/storage/XXXX-XXXX` e pontos de montagem USB comuns em centrais), com a
   permissão de leitura agora pedida ao abrir o app e o "acesso a todos os arquivos".
2. **Pasta autorizada no seletor do Android** (Storage Access Framework). Não depende das
   permissões de arquivo; a autorização fica salva.
3. **Biblioteca de mídia do Android** (MediaStore), a mesma que players do sistema costumam usar.

Uma forma que mostra pastas mas nenhuma música é recusada e aparece em Ferramentas com o motivo.

**Telas.** Uma tela inicial com Playlists, Pastas e Ferramentas e um mini player embaixo. O
player tem tela própria e ocupa a tela inteira, sem as barras do Android. O fundo é a capa
desfocada, pré-calculada, porque o desfoque em tempo real só existe no Android 12+. Os tamanhos se
ajustam a 1280×480 em 160 dpi e em 240 dpi.

**Reprodução em segundo plano.** O player roda num serviço com sessão de mídia e notificação
(Media3 MediaSessionService). A música continua com outro app na frente. A fila, a posição, o
aleatório, a repetição e o nome da playlist ficam salvos e voltam ao reabrir o app ou religar a
central.

**Playlists M3U/M3U8** (`:core-playlist`): UTF-8 com ou sem BOM, Windows-1252 nos M3U antigos.
Aceita caminhos relativos (inclusive `..`), com `\`, absolutos de outro aparelho
(`/storage/…`, `E:\…`) e `file://`. A busca tolera diferença de maiúsculas e de acentos NFC/NFD
(o macOS grava nomes em NFD). Músicas ausentes aparecem marcadas.

**Diagnóstico de armazenamento.** Para cada volume e caminho, o relatório traz o erro exato do
sistema (EACCES, ENOENT…), dono e permissões, o tipo de montagem (FUSE ou sdcardfs), se a central
tem o seletor de pastas, quantas músicas o Android indexou e as formas de leitura encontradas.

## Testes

### No Mac (JVM)

| Teste | Resultado |
|---|---|
| Leitor de playlists: formatos, codificações e caminhos (7 casos) | 7/7 |
| As 12 playlists reais do pendrive (1.261 entradas) localizadas nos arquivos do pendrive | 1.261/1.261 |
| `PcmHasher` (3) e leitor MP4 sintético (3) | 6/6 |

### Emulador Android 11 (x86_64, 1280×480, pendrive virtual FAT32 com músicas e playlists reais)

| Cenário | Resultado |
|---|---|
| Só "permissão de leitura", antes do Android indexar o pendrive | pastas visíveis, arquivos escondidos (sintoma da central); o app recusa essa forma e mostra os passos |
| Só "permissão de leitura", depois de indexado | músicas e playlists aparecem pelo acesso direto |
| "Acesso a todos os arquivos" | músicas e playlists pelo acesso direto |
| Pasta autorizada no seletor do Android (sem permissões de arquivo) | playlists, pastas e reprodução OK |
| Biblioteca de mídia do Android | playlists, pastas e reprodução OK |
| Playlist com `\`, maiúsculas trocadas, caminho absoluto, `file://` com `%20` e uma música ausente | as 3 existentes localizadas, a ausente marcada |
| Player em tela cheia: tocar, pausar, anterior/próxima, aleatório, repetir, barra de busca | OK |
| App em segundo plano | continua tocando, notificação de mídia ativa, tecla de mídia pausa |
| App fechado à força e reaberto | fila, faixa, posição, aleatório e nome da playlist restaurados |
| Teste completo: MD5 de ALAC 16/44,1, 16/48 e 24/96 contra o decodificador da Apple | 3/3 iguais |
| Layout em 160 dpi (1280×480 dp) e 240 dpi (853×320 dp) | as duas telas cabem |
| APK otimizado (R8) | abre, lê o pendrive, toca ALAC; ~52 MB de memória em uso |

### Central multimídia real

**Ainda não testado.** No emulador o seletor de pastas **não deixa escolher a raiz** de um cartão
de memória (regra do Android 11). Em pendrives USB o Android costuma permitir, mas isso depende da
central. Se o seletor recusar a raiz, os outros dois caminhos continuam valendo, e o diagnóstico
mostra qual deles funcionou.
