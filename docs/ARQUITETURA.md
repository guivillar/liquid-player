# Liquid Glass Player — Arquitetura e decisões técnicas

Player de música local para central multimídia Android 11, ARM32 (`armeabi-v7a`), tela 1280×480,
2 GB de RAM. Biblioteca em M4A/ALAC (16/44,1 até 24/192) num pendrive FAT32.

**Hardware:** central Android genérica instalada no lugar do rádio original, **sem botões no
volante**. Os controles de mídia do Android (sessão de mídia, notificação) continuam sendo
implementados para Bluetooth, notificação e eventuais botões do painel, mas não há integração
com volante a fazer.

## Plataforma

| Item | Decisão | Motivo |
|---|---|---|
| Linguagem | Kotlin + Android Views (sem Compose) | Inicialização e memória menores no hardware fraco |
| `minSdk` | **24 (Android 7.0)** | A especificação pedia 21 se não comprometesse a estabilidade. As versões estáveis atuais de Room, WorkManager e AndroidX Core exigem 23–24; manter 21 obrigaria a usar bibliotecas antigas. |
| `targetSdk` | 30 (Android 11) | Mesmo comportamento do aparelho; instalação fora da Play Store |
| `compileSdk` | 36 | Exigido pelo Media3 1.11.1 |
| ABIs | release: `armeabi-v7a`; debug: `armeabi-v7a` + `x86_64` (emulador) | A única parte nativa é o FFmpeg |
| Build | AGP 8.13.2, Gradle 8.14.7, Kotlin 2.4.21, KSP 2.3.14, JDK 21, NDK r27d (27.3.13750724) | Versões estáveis compatíveis entre si |

## Motor de áudio (prioridade absoluta: ALAC)

- **Media3 ExoPlayer 1.11.1.** O `Mp4Extractor` reconhece faixas ALAC (`audio/alac`) e entrega o
  "magic cookie" ao decodificador.
- **Ordem dos decodificadores:** decodificador ALAC do sistema/fabricante (via `MediaCodecList`),
  se existir; senão **FFmpeg 6.0** compilado só com `alac` e `aac` (módulo `:decoder-ffmpeg`,
  código do androidx/media 1.11.1, script `tools/compilar-ffmpeg.sh`).
- **Sem alternativa silenciosa:** o app registra e mostra qual decodificador tocou cada faixa.
- **Prova de decodificação correta:** ALAC é sem perdas, então o PCM decodificado tem de ter o mesmo
  MD5 que a referência gerada no Mac com `afconvert` (decodificador da Apple).
- **Hi-Res / bit-perfect:** no Android 11 o áudio passa pelo mixer do sistema, que normalmente
  reamostra para a taxa nativa (frequentemente 48 kHz). O app decodifica sem perdas, entrega na
  melhor precisão aceita e mostra "arquivo X → saída do sistema Y". **Não afirma bit-perfect.**

## Biblioteca e USB

- Três formas de ler o pendrive, testadas a cada abertura (`library/Sources.kt`); usa a que
  funcionar, com preferência pela que o usuário escolheu:
  1. **acesso direto** (`FileRoot`): volumes do `StorageManager`, pontos de montagem de
     `/proc/mounts` e nomes comuns em centrais (`usb`, `udisk`, `otg`). Precisa da permissão de
     leitura e, para ver arquivos que não são de música (playlists), de "acesso a todos os arquivos";
  2. **pasta autorizada** no seletor do Android (`TreeRoot`, Storage Access Framework): independe
     das permissões de arquivo; a autorização persiste;
  3. **biblioteca de mídia do Android** (`MediaStoreRoot`): só o que o Android indexou.
- Uma forma que mostra pastas mas nenhuma música é recusada (sintoma de permissão incompleta).
- Faixas identificadas por **caminho relativo dentro da raiz da biblioteca**, não pelo número de série
  do volume (que muda ao formatar o pendrive).
- Tags, capas e parâmetros de áudio lidos por um leitor MP4 próprio em Kotlin (`:core-metadata`),
  sobre um descritor de arquivo, igual para as três formas.
- Pendente (Etapa 4): índice em banco com varredura incremental, busca e visões por artista/álbum.

## Dados

Room/SQLite no armazenamento interno, modo WAL, transações, `integrity_check` periódico e cópia de
segurança semanal. Capas em cache em dois tamanhos reduzidos; nenhum áudio copiado para a central.

## Playlists (`:core-playlist`)

Importa `.m3u`/`.m3u8` (relativo, absoluto, `\`, `file://`; UTF-8 com alternativa Windows-1252).
Faixas não encontradas: busca por sufixo do caminho → nome + tamanho → artista + título; o que não
for achado fica marcado como ausente. Exporta com caminhos relativos em UTF-8.

## Estatísticas e TOP 10 (`:core-stats`)

- Conta uma reprodução ao atingir `min(60 s, 50% da duração)` de tempo efetivamente tocado; uma vez
  por execução da faixa. Progresso salvo a cada ~10 s e ao pausar.
- Semana segunda 00:00 → domingo 23:59:59, fuso local. Ordenação: reproduções, depois tempo ouvido.
- Geração em três camadas (WorkManager, inicialização do aparelho, verificação ao abrir o app),
  idempotente por chave da semana; histórico preservado.
- **Pendente de decisão do usuário:** gerar na virada de domingo para segunda com a semana recém-
  terminada (padrão adotado) ou no domingo com a semana anterior.

## Interface e reprodução em segundo plano

- Duas telas: **inicial** (Playlists, Pastas, Ferramentas e mini player) e **player em tela
  cheia** (sem barras do sistema). Views, sem Compose.
- 1280×480. Sem desfoque em tempo real (o `RenderEffect` só existe a partir do Android 12): fundo
  desfocado pré-calculado a partir da capa a cada troca de faixa, painéis translúcidos com borda de
  brilho, cantos arredondados. Tamanhos para telas baixas (240 dpi = 320 dp) e `values-h400dp`.
- O player vive num `MediaSessionService` (Media3), com notificação de mídia. As telas usam
  `MediaController`. Fila, posição e modos são salvos em `files/fila.json` e restaurados.

## Módulos

| Gradle | Pacote | Responsabilidade |
|---|---|---|
| `:core-metadata` | — | Metadata: leitor MP4, tags, capa, parâmetros ALAC/AAC |
| `:core-playlist` | — | Formato M3U/M3U8 |
| `:core-stats` | — | Regras de contagem e semana |
| `:decoder-ffmpeg` | `androidx.media3.decoder.ffmpeg` | AudioEngine nativo (FFmpeg ALAC/AAC) |
| `:app` | `player`, `audioengine`, `library`, `usb`, `playlist`, `stats`, `weekly`, `data`, `ui`, `settings`, `background`, `diagnostics` | Integração Android |

## Testes — onde cada coisa é comprovada

1. **JVM no Mac:** `:core-*` (inclusive o leitor MP4 contra as músicas reais).
2. **Emulador Android 11 x86_64** (`central_a11`, 1280×480, 160 dpi, 2 GB): app, banco, serviço,
   decodificação FFmpeg x86_64 com MD5.
3. **Central real:** somente pelo usuário, com o relatório da tela de Diagnóstico gravado no pendrive.
   Nenhum resultado de hardware real é declarado sem esse relatório.
