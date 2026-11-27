package it.angelo.controllorete

/**
 * Piccola tabella di produttori (primi 3 byte del MAC). È volutamente corta:
 * per l'elenco completo si può aggiungere il file OUI ufficiale IEEE negli asset.
 */
object Vendors {
    private val oui = mapOf(
        "B8:27:EB" to "Raspberry Pi", "DC:A6:32" to "Raspberry Pi", "E4:5F:01" to "Raspberry Pi",
        "00:0C:29" to "VMware", "00:50:56" to "VMware", "08:00:27" to "VirtualBox",
        "00:15:5D" to "Microsoft Hyper-V", "52:54:00" to "QEMU/KVM",
        "00:17:88" to "Philips Hue", "00:11:32" to "Synology", "18:B4:30" to "Nest",
        "70:EE:50" to "Netatmo", "24:0A:C4" to "Espressif (IoT)", "CC:50:E3" to "Espressif (IoT)",
        "84:F3:EB" to "Espressif (IoT)", "00:0E:58" to "Sonos", "5C:AA:FD" to "Sonos",
        "B8:E9:37" to "Sonos", "00:E0:4C" to "Realtek", "00:1B:21" to "Intel",
        "00:E0:FC" to "Huawei", "00:1F:A7" to "Sony", "00:09:BF" to "Nintendo",
        "00:1B:63" to "Apple", "00:25:00" to "Apple", "00:1C:B3" to "Apple",
    )

    fun lookup(mac: String?): String? {
        if (mac == null || mac.length < 8) return null
        val prefix = mac.uppercase().replace('-', ':').substring(0, 8)
        oui[prefix]?.let { return it }
        // Secondo bit del primo byte a 1 = indirizzo "locale": di solito MAC casuale per privacy.
        val first = prefix.substring(0, 2).toIntOrNull(16) ?: return null
        return if (first and 0x02 != 0) "MAC casuale (privacy)" else null
    }
}
