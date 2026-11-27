package it.angelo.controllorete

enum class DeviceType(val label: String) {
    ROUTER("Router"),
    PHONE("Telefono / tablet"),
    COMPUTER("Computer"),
    TV("TV / Chromecast"),
    SPEAKER("Altoparlante"),
    PRINTER("Stampante"),
    CAMERA("Videocamera"),
    NAS("NAS / archivio"),
    CONSOLE("Console di gioco"),
    IOT("Casa smart / IoT"),
    UNKNOWN("Sconosciuto"),
}
