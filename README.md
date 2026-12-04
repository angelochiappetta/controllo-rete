# Controllo Rete

App Android (Kotlin + Jetpack Compose) per tenere d'occhio la rete Wi-Fi di casa.

## Cosa fa
- **Scansione dispositivi**: trova i dispositivi collegati alla tua rete con IP, nome di rete, MAC e produttore (quando disponibili). Oltre a ping e porte TCP ascolta mDNS/Bonjour, SSDP/UPnP e NetBIOS, così trova anche i dispositivi che ignorano il ping; il timeout si adatta alla velocità della rete e le reti fino a /22 vengono scansionate per intero.
- **Stato e latenza**: per ogni dispositivo mostra se è online e il tempo di risposta.
- **Monitoraggio**: con "Monitora" ricontrolla tutti i dispositivi ogni 30 secondi e rifà la scansione completa ogni 2,5 minuti circa.
- **Avvisi**: notifica quando entra un dispositivo mai visto o quando uno va offline.
- **Dettaglio dispositivo**: nome personalizzato, ping x10 con perdita pacchetti, scansione delle porte comuni.
- **Info rete**: nome Wi-Fi, IP, router, DNS, velocità collegamento, segnale e test di velocità in download.

## Limiti di Android da sapere
- **MAC e produttore**: da Android 10 il sistema non permette più alle app di leggere la tabella ARP, quindi sulla maggior parte dei telefoni recenti il MAC risulta "non disponibile". IP, nome e stato funzionano comunque.
- **Nome Wi-Fi**: Android lo mostra solo se concedi il permesso Posizione e la posizione è attiva.
- **Monitoraggio**: funziona mentre l'app è aperta.
- **Isolamento client**: nelle reti ospiti, aziendali e negli hotspot i dispositivi spesso non possono vedersi tra loro; lì l'app trova solo il router e sé stessa.
- **Bloccare dispositivi**: dipende dal router, non è possibile in modo generico.

## Come ottenere l'APK

### Opzione A: GitHub Actions (senza installare niente)
1. Carica questa cartella in un repository GitHub (ramo `main`).
2. Vai nella scheda **Actions**: il workflow "Compila APK" parte da solo.
3. A fine compilazione apri l'esecuzione e scarica l'artefatto **ControlloRete-apk**.

### Opzione B: Android Studio
1. Installa [Android Studio](https://developer.android.com/studio).
2. File > Open e scegli questa cartella. Attendi la sincronizzazione di Gradle.
3. Collega il telefono con il debug USB attivo e premi Run, oppure Build > Build APK(s).

### Installare l'APK sul telefono
Copia il file `.apk` sul telefono, aprilo e consenti "Installa app sconosciute" quando richiesto.
