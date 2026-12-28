<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="branding/logo-scuro.svg"><img src="branding/logo.svg" width="420" alt="OpenRadioTuner"></picture></p>

<p align="center"><b>La radio via internet per Android, Android Auto e Windows.</b> Gratis, senza pubblicità né account. · <a href="README.md">English</a></p>

<p align="center"><a href="https://github.com/jeko1975/OpenRadioTuner/releases/latest"><b>Scarica per Android e Windows</b></a></p>

<img src="docs/stili.png" width="760" alt="OpenRadioTuner su Windows: la scelta fra i dodici stili">

- **Tutte le stazioni del tuo paese**, o di più paesi, dall'elenco pubblico [Radio Browser](https://www.radio-browser.info): popolari, per genere, dalla A alla Z, ricerca.
- **Preferite**, loghi e titolo del brano quando la stazione lo manda.
- **Pausa e 30 secondi indietro** sulla diretta, poi si torna in diretta. Su Android si accende in *Impostazioni → Ascolto*: in pausa consuma dati.
- **Dodici stili**: equalizzatore, occhio magico, VU meter, giradischi, cassetta… che si muovono col suono.
- Italiano, inglese, francese, tedesco, spagnolo.

Serve internet: non è un ricevitore FM o DAB.

## Android e Android Auto

<img src="docs/auto.png" height="300" alt="Le stazioni popolari sullo schermo di Android Auto"> <img src="docs/telefono.png" height="300" alt="OpenRadioTuner, Android">

Da Android 8. In auto è un'app di musica: dallo schermo si sfogliano preferite, popolari e generi, funzionano i tasti del volante e si può
chiedere una stazione all'assistente. I dodici stili sono sul telefono: in Android Auto l'aspetto delle app di musica lo decide Android Auto.

Android Auto nasconde le app che non vengono dal Play Store. Per vederla: impostazioni di Android Auto → dieci tocchi su *Versione* → ⋮ →
*Impostazioni sviluppatore* → *Origini sconosciute*, poi accenderla in *Personalizza Avvio app*. Su certi telefoni non basta: `tools/installa.ps1` la installa dal PC dichiarando il Play Store come provenienza.

Si compila con `android/build.ps1` (JDK 21, Android SDK 35, Gradle 8.14), oppure con `gradle assembleDebug` dentro `android`.

## Windows

Un file solo, `OpenRadioTuner.exe`, niente da installare: Windows 10 o 11 con WebView2, che c'è già. Preferite e impostazioni stanno in
`%LOCALAPPDATA%\OpenRadioTuner`. Il programma non è firmato: al primo avvio SmartScreen può avvisare.

Si compila con `windows/build.ps1` (Python 3.14). La finestra è una pagina che il programma serve a se stesso su `127.0.0.1`, dietro una chiave casuale.

## Riservatezza

Nessuna statistica e nessun nostro server. L'app parla con Radio Browser per l'elenco, con la stazione che ascolti e coi siti delle stazioni per i
loghi. Cosa ascolti non viene comunicato a nessuno.

## Cartelle

| Cartella | |
|---|---|
| `android/` | L'app Android (Kotlin, Media3) |
| `windows/` | L'app Windows (Python, WebView2) e le sue prove |
| `tools/comuni.py` | Prende testi, generi e stili dai sorgenti Android per Windows, così restano uguali |
| `branding/` | Logo e icone; li disegna tutti `genera.py` |

Il sintonizzatore è nato dentro [OpenBoxAuto](https://github.com/jeko1975/OpenBoxAuto). Licenza: [GPL-3.0](LICENSE). Nomi e loghi delle stazioni sono dei rispettivi proprietari.
