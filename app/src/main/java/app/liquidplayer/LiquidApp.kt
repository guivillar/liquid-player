package app.liquidplayer

import android.app.Application

/**
 * Ponto de entrada do aplicativo.
 *
 * Organização dos pacotes (mapeamento dos módulos pedidos na especificação):
 * - `player`      Player: serviço de reprodução Media3 e controles.
 * - `audioengine` AudioEngine: escolha do decodificador (sistema ou FFmpeg) e saída de áudio.
 * - `library`     Library: indexação incremental da biblioteca.
 * - `usb`         USBManager: volumes removíveis, montagem e remoção.
 * - `playlist`    Playlist: gerenciamento (o formato M3U fica em :core-playlist).
 * - `stats`       Statistics: registro de reproduções (as regras ficam em :core-stats).
 * - `weekly`      WeeklyTop: geração do TOP 10 DA SEMANA e histórico.
 * - `data`        Database: Room/SQLite.
 * - `ui`          UI: telas Liquid Glass.
 * - `settings`    Settings: preferências.
 * - `background`  Background: WorkManager, inicialização após boot.
 * - `diagnostics` Diagnóstico do aparelho (codecs, saída de áudio, USB, teclas).
 * Metadata (tags e capas) fica em :core-metadata.
 */
class LiquidApp : Application()
