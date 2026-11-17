# Etapa 3 — Protótipo funcional de áudio: resultados

Data: 17/11/2026. APK: `dist/LiquidPlayer-0.3.0-etapa3-armeabi-v7a.apk` (4,8 MB, somente ARM32).

Os resultados abaixo estão separados por onde foram obtidos. **Nada foi testado ainda na central
multimídia real**: isso depende do relatório que o próprio app grava no pendrive (ver
[INSTALACAO.md](INSTALACAO.md)).

## 1. Testes automatizados no Mac (JVM)

| Teste | Resultado |
|---|---|
| Leitor MP4 (`:core-metadata`) contra **359 músicas reais** da biblioteca, comparando com o `afinfo` da Apple: codec, taxa, bits, canais, duração (±1 s), número de pacotes e bytes de áudio | 359/359 iguais |
| Leitor MP4 com arquivos sintéticos (ALAC 24/192 com capa, 16/44,1 sem capa, arquivo inválido) | 3/3 |
| Conversão do PCM para o MD5 canônico (`PcmHasher`): 24 bits via float, 16 bits via float e PCM 16 direto | 3/3 |

Formatos encontrados na biblioteca: ALAC 16/44,1 (199), 16/48 (4), 24/44,1 (75), 24/48 (70),
24/88,2 (1), 24/96 (9), 24/192 (1). Nenhum arquivo AAC.

## 2. Emulador Android 11 (x86_64, 1280×480, 160 dpi, 2 GB) no Mac

O emulador não executa código ARM (a imagem não traz tradução ARM), então aqui roda o **mesmo
FFmpeg compilado para x86_64**. O código ARM32 foi compilado e verificado estaticamente (ELF32,
ARM, EABI5, depende só de `libandroid`, `liblog`, `libm`, `libdl`, `libc`), mas **só roda de
verdade na central**.

### Decodificação bit a bit (prova de ALAC correto)

Um arquivo de cada formato foi decodificado inteiro pelo FFmpeg dentro do app; o MD5 do PCM foi
comparado com o do decodificador da Apple (`afconvert`, `tools/referencia-alac.py --compara`):

| Formato | Arquivo | MD5 igual ao da Apple |
|---|---|---|
| ALAC 16-bit/44,1 kHz | blink-182 — Built This Pool | sim |
| ALAC 16-bit/48 kHz | Alex Melton — Saint-Tropez | sim |
| ALAC 24-bit/44,1 kHz | jxdn — Happy Holidays, You Bastard | sim |
| ALAC 24-bit/48 kHz | Simple Plan — What's New Scooby-Doo | sim |
| ALAC 24-bit/88,2 kHz | YUNGBLUD — The Emperor | sim |
| ALAC 24-bit/96 kHz | Dogleg — Kawasaki Backflip | sim |
| ALAC 24-bit/192 kHz | Pink Floyd — Wish You Were Here | sim |

Nenhuma amostra limitada nem inexata na volta do float para inteiro: a saída em float preserva os
24 bits. A velocidade medida no emulador (6× a 23× o tempo real) **não representa a central**.

### Reprodução no player (Media3)

Para cada formato: tocar 4 s, buscar para 60% da faixa e tocar mais 3 s.

| Formato | Decodificador usado | Saída entregue ao Android | Underruns | Resultado |
|---|---|---|---|---|
| AAC 44,1 (gerado para teste) | `c2.android.aac.decoder` (sistema) | PCM 16-bit, 44,1 kHz | 0 | OK |
| ALAC 16/44,1 | FFmpeg ALAC | PCM float, 44,1 kHz | 0 | OK |
| ALAC 16/48 | FFmpeg ALAC | PCM float, 48 kHz | 0 | OK |
| ALAC 24/44,1 | FFmpeg ALAC | PCM float, 44,1 kHz | 0 | OK |
| ALAC 24/48 | FFmpeg ALAC | PCM float, 48 kHz | 0 | OK |
| ALAC 24/88,2 | FFmpeg ALAC | PCM float, 88,2 kHz | 0 | OK |
| ALAC 24/96 | FFmpeg ALAC | PCM float, 96 kHz | 0 | OK |
| ALAC 24/192 | FFmpeg ALAC | PCM float, 192 kHz | 0 | OK |

- O Android 11 do emulador **não tem decodificador ALAC** (confirmado pela lista de codecs), o que
  confirma que o FFmpeg é necessário em aparelhos sem decodificador do fabricante.
- O app entrega o áudio na taxa original; o mixer do Android converte para a taxa nativa da saída
  (44,1 kHz no emulador). Por isso **não há afirmação de bit-perfect** na saída física.
- APK otimizado (R8) também testado no emulador: abre, carrega o FFmpeg e toca o ALAC 24/192 com
  capa e tags. Memória do app em uso: ~29 MB (PSS).

## 3. Central multimídia real

Pendente. O botão **Teste completo** do app repete os testes da seção 2 na central e grava
`LiquidPlayer-relatorio-AAAAMMDD-HHMMSS.txt` na pasta testada. Esse relatório responde:

- se a central tem decodificador ALAC do fabricante e se ele é bit a bit correto;
- a velocidade real de decodificação de cada formato (crítico para 24/192);
- a taxa nativa da saída de áudio e a densidade da tela;
- onde e como o pendrive é montado;
- quais teclas chegam ao app, se o painel tiver botões físicos (a central não tem botões no volante).
