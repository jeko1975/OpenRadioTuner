<p align="center"><img src="branding/logo.svg" width="420" alt="OpenRadioTuner"></p>

<p align="center"><b>La radio via internet per Android, Android Auto e Windows.</b> Gratis, senza pubblicità né account. · <a href="README.md">English</a></p>

<p align="center"><a href="https://github.com/jeko1975/OpenRadioTuner/releases/latest"><b>Scarica per Android e Windows</b></a></p>

<p align="center">
  <img src="docs/demo/openradiotuner-demo.webp" width="800" alt="Video dimostrativo di OpenRadioTuner: stazioni per genere, ricerca, stili animati, equalizzatore e 30 secondi indietro su Windows, poi l'app sul telefono e Android Auto">
  <br><a href="https://github.com/jeko1975/OpenRadioTuner/raw/main/docs/demo/openradiotuner-demo.mp4">Scarica il video</a> (MP4, senza audio)
</p>

- **Tutte le stazioni del tuo paese**, o di più paesi, dall'elenco pubblico [Radio Browser](https://www.radio-browser.info): popolari, per genere, dalla A alla Z, ricerca.
- **Canali tematici**: se l'emittente ha altri canali nell'elenco, un pulsante sotto l'animazione grande li mostra tutti.
- Qualche canale tematico che in Radio Browser non c'è (RTL 102.5 Caliente, Napulè…) è già nell'app.
- **Aggiungi una radio**: quelle che mancano dall'elenco, con l'indirizzo del loro flusso o solo quello del loro sito (nelle impostazioni): l'app cerca il flusso nella pagina, nel suo lettore e nell'elenco, e lo trova per la maggior parte delle radio, non per tutte. Su Android anche condividendo la pagina dal browser.
- **Preferite** nell'ordine che vuoi (si trascinano), anche divise in gruppi, loghi e titolo del brano quando la stazione lo manda.
- **Timer di spegnimento**: il volume scende piano e la radio si ferma.
- **Sveglia** con la tua stazione, una volta o nei giorni che vuoi: il volume sale piano e con *Ancora 10 minuti* si rimanda. Se la stazione non risponde suona un tono. Su Windows il programma deve essere aperto e il computer acceso, non in sospensione.
- **Chromecast**: la stazione suona sulla cassa o sul televisore della tua rete, e telefono o computer fanno da telecomando. Lì non ci sono titoli dei brani, equalizzatore e 30 secondi indietro, e qualche stazione può rifiutare. È nuovo e finora provato solo con un Chromecast simulato: [raccontaci](https://github.com/jeko1975/OpenRadioTuner/issues) come va col tuo.
- **Riparte col Bluetooth dell'auto** (Android, spento finché non lo accendi in *Impostazioni → Ascolto*): se la radio suonava quando sei sceso, riparte quando torni.
- **Riquadro per la schermata Home** (Android), e le tue radio come icone nella Home.
- **Stazioni recenti e brani ascoltati**, da cercare sul web o copiare; una stazione **a caso** quando non sai cosa ascoltare.
- **Copia delle preferite** in un file, uguale su Android e Windows. Legge anche gli elenchi M3U, PLS e OPML di altri lettori, e salva in M3U.
- **Pausa e 30 secondi indietro** sulla diretta, poi si torna in diretta. Su Android si accende in *Impostazioni → Ascolto*: in pausa consuma dati.
- **Tasti multimediali** della tastiera e delle cuffie: pausa, ripresa, stazione successiva e precedente.
- **Equalizzatore**: sette bande e regolazioni pronte, su Android (anche in auto) e Windows.
- **Ventidue stili animati**: barre del suono, occhio magico, VU meter, giradischi, cassetta, fiamme, città di notte, pianoforte, lampada lava… che si muovono col suono.
- Italiano, inglese, francese, tedesco, spagnolo.

Serve internet: non è un ricevitore FM o DAB.

## Android e Android Auto

<img src="docs/telefono.png" height="330" alt="OpenRadioTuner, Android: le popolari con la barra del lettore, il lettore grande col giradischi, l'equalizzatore, lo stile autoradio anni 80"> <img src="docs/auto.png" height="330" alt="Le stazioni popolari sullo schermo di Android Auto">

Da Android 8. In auto è un'app di musica: dallo schermo si sfogliano preferite, popolari e generi, funzionano i tasti del volante e si può
chiedere una stazione all'assistente. La barra in basso apre il lettore grande, con lo stile animato e l'equalizzatore; col telefono in orizzontale e sui tablet
lo stile si vede in grande anche accanto alle stazioni. I ventidue stili sono sul telefono: in Android Auto l'aspetto delle app di musica lo decide Android Auto.

Android Auto nasconde le app che non vengono dal Play Store. Per vederla: impostazioni di Android Auto → dieci tocchi su *Versione* → ⋮ →
*Impostazioni sviluppatore* → *Origini sconosciute*, poi accenderla in *Personalizza Avvio app*. Su certi telefoni non basta: `tools/installa.ps1` la installa dal PC dichiarando il Play Store come provenienza. In certe auto Android Auto la nasconde lo stesso, perché chiede al Play Store se l'app arriva davvero da lì (visto su un Pixel 7).

Si compila con `android/build.ps1` (JDK 21, Android SDK 35, Gradle 8.14), oppure con `gradle assembleDebug` dentro `android`.

## Windows

<img src="docs/windows-it.png" width="760" alt="OpenRadioTuner su Windows: preferite a sinistra, stazioni al centro, stile animato in grande a destra, lettore in basso con lo stile in piccolo">

<img src="docs/stili.png" width="760" alt="La scelta fra i ventidue stili">

Un file solo, `OpenRadioTuner.exe`, niente da installare: Windows 10 o 11 con WebView2, che c'è già. Preferite e impostazioni stanno in
`%LOCALAPPDATA%\OpenRadioTuner`. Il programma non è firmato: al primo avvio SmartScreen può avvisare.

Si compila con `windows/build.ps1` (Python 3.14). La finestra è una pagina che il programma serve a se stesso su `127.0.0.1`, dietro una chiave casuale.

## Riservatezza

Nessuna statistica e nessun nostro server. L'app parla con Radio Browser per l'elenco, con la stazione che ascolti e coi siti delle stazioni per i
loghi. Cosa ascolti non viene comunicato a nessuno. I dettagli sono nell'[informativa sulla privacy](PRIVACY.md).

## Cartelle

| Cartella | |
|---|---|
| `android/` | L'app Android (Kotlin, Media3) |
| `windows/` | L'app Windows (Python, WebView2) e le sue prove |
| `tools/comuni.py` | Prende testi, generi e stili dai sorgenti Android per Windows, così restano uguali |
| `branding/` | Logo e icone; li disegna tutti `genera.py` |

Il sintonizzatore è nato dentro [OpenBoxAuto](https://github.com/jeko1975/OpenBoxAuto). Licenza: [GPL-3.0](LICENSE). Nomi e loghi delle stazioni sono dei rispettivi proprietari. Bandiere su Windows: Noto Color Emoji di Google, [SIL OFL 1.1](windows/web/bandiere-licenza.txt).
