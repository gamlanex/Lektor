# Lektor (nazwa robocza) — koncepcja

Aplikacja na Androida z obsługą **Android Auto** do słuchania w samochodzie
książek czytanych i podcastów z YouTube — **bez interfejsu YouTube / YouTube Music**
i z minimalnym udziałem programów Google.

Data: 2026-10-16

---

## 1. Główna idea

- W aucie **rozmawiasz z AI**: mówisz, czego szukasz, AI dopytuje, proponuje,
  odpowiada na pytania (kto czyta, ile trwa, czy cała książka) — aż do decyzji:
  **graj** albo **zapisz na stałą listę**.
- Telefon służy do przygotowania (szukanie, porządkowanie), auto do słuchania.
- Źródło treści: **YouTube** (audio przez NewPipeExtractor).
  Wersja instalowana z APK, nie przez Play Store.

## 2. Dwie listy (w aucie i na telefonie)

| Lista | Co zawiera | Skąd |
|---|---|---|
| **Moja lista** | stała lista do słuchania | dodane na telefonie lub przepisane z Wyników |
| **Wyniki** | ponumerowane wyniki ostatniej rozmowy/wyszukiwania | AI, dynamicznie |

- Ta sama lista widoczna w aucie i na telefonie, zmienia się na żywo w trakcie rozmowy.
- Klik = graj. Głosem: „graj pozycję 5”.
- Głosem: „przepisz piątkę na stałą listę” → przenosi z Wyników do Mojej listy.
- Przycisk **„Zapisz na stałe”** na ekranie odtwarzania (bez mówienia).
- W czasie jazdy lista krótka (~10 pozycji), bo Android Auto może skracać długie listy.

## 3. Rozmowa z AI

Przykład:

> **Ty:** Chcę jakiś kryminał po polsku, cała książka, tylko nie Sherlock.
> **AI:** Mam sześć propozycji. Jeden: *Wydrążona iglica*, Leblanc, 7 godzin…
> **Ty:** Kto czyta dwójkę?
> **AI:** …
> **Ty:** Zapisz jedynkę na stałe, a dwójkę graj.
> **AI:** Zapisane. Gram.

Przepływ techniczny jednej wypowiedzi:

1. Przycisk **„Rozmowa”** w naszej aplikacji w aucie → nagranie głosu (własny mikrofon).
2. Mowa → tekst (własna usługa STT, dobra dla polskiego).
3. Tekst + kontekst rozmowy + aktualne listy → **model AI**.
4. AI decyduje: `szukaj(...)` / `graj(N)` / `zapisz(N)` / `odpowiedz(...)`.
   - `szukaj`: AI buduje kilka zapytań do YouTube, aplikacja pobiera kandydatów
     (tytuł, kanał, długość, opis), AI wybiera i układa ~10 najlepszych.
5. Odpowiedź AI → głos (własna usługa TTS) + aktualizacja listy Wyniki.
6. Na czas rozmowy odtwarzanie pauzuje/ścisza się, potem wraca.

## 4. Udział Google — minimum

| Element | Kto |
|---|---|
| Ekran w aucie | Android Auto (nie do ominięcia) — pokazuje tylko nasze listy |
| Treści | YouTube jako źródło dźwięku — bez jego aplikacji i wyszukiwarki |
| Rozumienie, dialog, wyszukiwanie, wybór | nasze AI |
| Rozpoznawanie mowy | nasze STT (bez Asystenta Google) |
| Głos AI | nasze TTS |

**Plan awaryjny**, gdyby mikrofon w Android Auto nie był dostępny dla naszej aplikacji:
mowa → tekst przez wbudowaną lupę Android Auto (Google tylko jako „uszy”),
cała reszta po naszej stronie.

## 5. Jak działa Android Auto (dla porządku)

- Nasza aplikacja **nie rysuje** ekranu auta. Udostępnia dane (drzewo pozycji)
  i odtwarzacz przez `MediaLibraryService` (media3).
- Android Auto rysuje z tego zakładki/listy i ekran odtwarzania w swoich szablonach.
- My decydujemy: jakie listy, co w nich, w jakiej kolejności, własne przyciski.
- Google decyduje: wygląd, limity list w czasie jazdy, brak klawiatury w ruchu.

## 6. Funkcje odtwarzania (kolejne etapy)

- Pamiętanie pozycji dla każdej pozycji, „Kontynuuj”.
- Książka jako całość: sklejanie części / playlist YouTube, rozdziały z opisu filmu.
- −15 s / +30 s, poprzedni/następny rozdział, szybkość 1.0 / 1.25 / 1.5.
- Pobieranie na zapas przez Wi-Fi (bez zasięgu w tunelu nic się nie tnie).
- Wycinanie ciszy, wyrównanie głośności (hałas w aucie).
- SponsorBlock — pomijanie wstawek sponsorów w podcastach.
- Telefon: „Udostępnij → Lektor” z aplikacji YouTube dodaje do Mojej listy.

## 7. Etapy

| Etap | Zakres |
|---|---|
| **0. Prototyp mikrofonu** ✅ zbudowany, czeka na test w aucie | aplikacja widoczna w Android Auto, dwie listy, przycisk „Rozmowa” nagrywa 5 s i odtwarza nagranie + diagnostyka (czy mikrofon działa, który mikrofon) |
| **1. Minimum** ✅ zbudowany (wyszukiwanie w aucie i na telefonie, pamiętanie pozycji, szybkość) | YouTube: wyszukiwanie i audio (NewPipeExtractor), Moja lista trwała, pamiętanie pozycji, szybkość |
| **2. Rozmowa** ✅ zbudowana (Claude + systemowe STT/TTS; własne STT/TTS później) | STT + AI + TTS, dialog, „graj N”, „zapisz N” |
| **3. Wygoda** | sklejanie książek, rozdziały, pobieranie na zapas, Kontynuuj |
| **4. Szlif** | wycinanie ciszy, głośność, SponsorBlock, Udostępnij z YouTube |
| **5. Opcjonalnie** | wersja sklepowa (RSS / Podcast Index + Wolne Lektury) na tym samym kodzie |

## 8. Technologia

- Kotlin, Jetpack Compose (telefon), androidx **media3** (ExoPlayer + MediaLibraryService).
- minSdk 26, target/compile 35.
- Instalacja: plik APK. W Android Auto trzeba włączyć tryb dewelopera
  i opcję **„Nieznane źródła”**, żeby aplikacja spoza Play Store była widoczna.

## 9. Ryzyka

| Ryzyko | Co robimy |
|---|---|
| Mikrofon niedostępny dla naszej aplikacji w Android Auto | Etap 0 to sprawdza; plan awaryjny w pkt 4 |
| YouTube zmienia coś i wyciąganie audio przestaje działać | aktualizacja biblioteki NewPipeExtractor (zwykle dni) |
| Opóźnienie rozmowy (STT + AI + wyszukiwanie + TTS) | krótkie odpowiedzi, równoległe zapytania, komunikat „szukam…” |
