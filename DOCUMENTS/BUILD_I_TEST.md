# Budowanie i test (etap 0 + etap 1)

Wersje dobrane pod zainstalowane Android Studio: **AGP 8.4.0**, Gradle 8.6, Kotlin 2.0.21
(nowsze AGP Android Studio odrzuca: „Latest supported version is AGP 8.4.0”).

## Budowanie

Z Android Studio: otwórz katalog `project_CAR_AUDIO` → Build → Build APK.

Z wiersza poleceń (PowerShell):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:TEMP = "C:\Users\SDABROWIECKI\.jtmp"; $env:TMP = $env:TEMP
.\gradlew.bat assembleDebug
```

Ustawienie `TEMP` na krótką ścieżkę jest potrzebne, bo przy skróconej ścieżce
`C:\Users\SDABRO~1\...` Gradle zgłasza `Unable to establish loopback connection`.

Wynik: `app\build\outputs\apk\debug\app-debug.apk`

## Instalacja na telefonie

1. Skopiuj `app-debug.apk` na telefon i otwórz (zezwól na instalację z tego źródła).
2. Uruchom **Lektor** i zgódź się na **mikrofon** i **powiadomienia**.
3. Sprawdź na telefonie przycisk **🎤 Rozmowa** — po 5 s w „Wyniki” pojawi się
   „Nagranie … – poziom X%” i odtworzy się nagranie. To jest punkt odniesienia.

## Włączenie w Android Auto (aplikacja spoza Play Store)

Bez tego Android Auto **w ogóle nie pokazuje** aplikacji spoza Play Store
(nie ma jej też na liście do dodania).

1. Telefon: Ustawienia → Android Auto
   (Samsung: Ustawienia → Połączone urządzenia → Android Auto).
2. Przewiń na sam dół, kliknij **ok. 10× w „Wersja”** → potwierdź „Zezwolić na ustawienia programisty?”.
3. Menu ⋮ (prawy górny róg) → **Ustawienia programisty** → zaznacz **„Nieznane źródła”**.
4. Wróć do ustawień Android Auto → **„Dostosuj program uruchamiający”** → zaznacz **Lektor**.
5. Odłącz i podłącz telefon do auta (albo wymuś zatrzymanie Android Auto).

### Instalacja „jak ze sklepu” (bez Nieznanych źródeł)

Android Auto ukrywa aplikacje z `installerPackageName=null` (APK z pliku albo z Android Studio).
Instalacja z oznaczeniem instalatora jako Play Store omija ten filtr:

```powershell
adb install -r -i com.android.vending app\build\outputs\apk\debug\app-debug.apk
```

Uwaga: zwykłe **Run** z Android Studio instaluje bez tego oznaczenia, więc Lektor znowu zniknie z Auto.
Albo dodaj w Android Studio: Run → Edit Configurations → app → Install Flags: `-i com.android.vending`,
albo raz na zawsze włącz „Nieznane źródła” (kroki wyżej).

Manifest APK sprawdzony (2026-10-16): wpis `com.google.android.gms.car.application`,
`automotive_app_desc` z `media`, eksportowana usługa `MediaBrowserService` — wszystko jest.

## Co testujemy w aucie

| Krok | Czego oczekujemy |
|---|---|
| Otwórz Lektor w aucie | zakładki **Moja lista** i **Wyniki** |
| Moja lista → 1. | gra rozdział „Znak czterech” (Wolne Lektury) |
| Wyniki → **🎤 Rozmowa – nagraj 5 s**, mów 5 s | po chwili słychać nagranie w głośnikach auta |
| Wyniki → nowy wiersz „Nagranie …” | odczytaj: poziom %, typ mikrofonu, „FGS mikrofonu: …” |
| Na ekranie odtwarzania: przyciski **Rozmowa**, **Zapisz na stałe** | Rozmowa = to samo nagranie; Zapisz = przeniesienie do Mojej listy |

### Jak czytać diagnostykę

- **poziom > ~5%** i słychać głos → mikrofon działa, droga „własne STT” jest otwarta.
- **CISZA** → system daje aplikacji pusty dźwięk (mikrofon zablokowany w tle).
- **FGS mikrofonu: odmowa (…)** → Android nie pozwolił uruchomić usługi mikrofonu z tła.
- **mikrofon: telefon / Bluetooth / USB** → który mikrofon nagrywał
  (Bluetooth/USB zwykle = mikrofon auta).

Zanotuj wynik dla: połączenia kablem i bezprzewodowo, z aplikacją Lektor otwartą
na telefonie i zamkniętą. Od tego zależy, czy rozmowę robimy własnym mikrofonem,
czy przez plan awaryjny (lupa Android Auto).

## Ekran telefonu

- **Pole wyszukiwania**: kliknięcie = słucha (mikrofon pulsuje), po pauzie w mówieniu
  samo uruchamia wyszukiwanie. Ikona klawiatury = wpisywanie tekstu. ✕ = przerwij.
- Pod polem dwa przyciski **Moja lista** / **Wyniki** z liczbą pozycji.
  Po każdym wyszukiwaniu włączają się Wyniki, ale można przełączać.
- Karta: miniatura z numerem, tytuł, kanał · długość · rok. Zakładka+ = zapisz na stałe,
  kosz (w Mojej liście) = usuń. Grająca pozycja jest podświetlona.
- Mini odtwarzacz na dole: postęp, szybkość, −15 s, pauza/graj, +30 s, zapisz.
- Ikona mikrofonu w nagłówku = test mikrofonu z etapu 0.

Rozpoznawanie mowy w polu to na razie systemowy silnik telefonu (bez interfejsu Google);
w etapie 2 zastąpi go własne STT.

Sprawdzone na emulatorze Pixel 7a (API 35), 2026-10-16: wyszukiwanie tekstem,
przełączanie list, odtwarzanie audio z YouTube, przewijanie +30 s.
Głosu w emulatorze nie testowałem.

## Playlisty (jak kolekcje w Kindle)

- Moja lista to cała biblioteka; playlisty to tylko etykiety (`Playlists.kt`, osobny plik `playlists`,
  format Mojej listy bez zmian). Jedna książka może być na kilku playlistach.
- Telefon: taby Moja lista / Szukaj / Czat; na Mojej liście listwa przewijana w bok:
  `Wszystkie · Słucham · <playlisty> · ✎`. Wybór playlisty nie jest zapamiętywany (start zawsze „Wszystkie”).
- Taby „segregatorowe”: wybrany tab i jego strona mają wspólny obrys w kolorze trybu.
- Dotknięcie książki = graj; **przytrzymanie** = **menu książki** (panel od dołu): u góry ta książka
  (playlisty z ptaszkami zapisywanymi od razu, nowa playlista, pobierz/usuń pobrane, usuń z listy),
  niżej, oddzielone grubą kreską, **„Cała lista <nazwa>” → „Ułóż kolejność książek”** (na „Słucham” brak).
- Tryb **Ułóż** (z menu książki): karty się trzęsą, ≡ po prawej –
  przeciągnij; „Gotowe” lub Wstecz kończy.
  Kolejność zapisuje się po każdym upuszczeniu, osobno dla „Wszystkie” i każdej playlisty
  (`reorderWithin`: filtr/część listy nie psuje reszty). Zaczęte książki („Słuchane teraz”) zostają
  automatycznie na górze i nie mają ≡. Na „Słucham” przytrzymanie otwiera od razu okienko playlist.
- W Szukaj „dodaj” otwiera okienko z checkboxami (można nic nie zaznaczyć). Zmiany dopiero po „Gotowe”.
- ✎ przypięty po prawej stronie listwy (nie przewija się) = ekran Playlisty: nowa, zmiana nazwy,
  kolejność (↑↓), usunięcie (książki zostają). Przeciąganie: biblioteka `sh.calvin.reorderable`.
- Kosz na playliście: „Tylko z <playlisty>” albo „Usuń całkiem”; na „Wszystkie” – usuń całkiem.
- Auto: trzy zakładki jak na telefonie; na górze Mojej listy (grupa „Skróty”) pod „Mów” wiersz
  **„Playlisty (N) ›”** – w środku Słucham + Twoje playlisty, w każdej siatka jej książek.
- Głos (Moja lista): „pokaż kryminały” = wybór playlisty, „pokaż wszystko” = cała lista;
  „usuń trzecią” na playliście zdejmuje tylko z niej.

## Zakładki
- Osobno od pozycji słuchania (`Bookmarks.kt`, plik `bookmarks`): zgubienie pozycji ich nie rusza.
  Usunięcie książki z Mojej listy kasuje też jej zakładki.
- Telefon: przycisk z zakładką w odtwarzaczu (zamiast dawnego „Zapisz na stałe”) – dźwięk, wibracja,
  komunikat „Zakładka 1:23:45”. Na pasku postępu (karta i odtwarzacz) jasne kreski w miejscach zakładek.
- Menu książki (przytrzymanie): sekcja „Zakładki (n)” – ▶ gra od tego miejsca, ✕ usuwa (z „Cofnij”),
  „Usuń wszystkie zakładki” z potwierdzeniem. Podwójne naciśnięcie w odstępie < 15 s nie robi duplikatu.
- Auto: przycisk „Zakładka” w odtwarzaczu zamiast „Zapisz” (po naciśnięciu przez 4 s „Zakładka ✓ 1:23:45”).
  Na Mojej liście w „Skrótach” kafelek **„Zakładki (n)”**: okładki książek z zakładkami, w środku lista
  zakładek (czas, data); dotknięcie gra od tego miejsca.
- Głos (⏮ / Słucham, także w czacie): „zakładka”, „dodaj zakładkę”, „zaznacz to miejsce” – dodaje;
  „wróć do zakładki” – ostatnio dodana zakładka tej książki; „usuń zakładkę” – ostatnio dodana;
  „usuń wszystkie zakładki” – pyta „na pewno?”, „tak” kasuje.
- Granie od zakładki najpierw przestawia zapisaną pozycję (i pauzuje), żeby ochrona przed cofnięciem
  pozycji o > 5 min nie trzymała starego miejsca. Wpisy w `diag.log`: „Bookmark added/removed/play”.

## Etap 2: rozmowa z AI

Włączenie: na telefonie ikona ✨ w nagłówku → wybierz **OpenAI** (domyślnie) lub **Claude** →
wklej klucz → Zapisz. Ikona robi się pomarańczowa. Bez klucza Lektor działa jak zwykła wyszukiwarka.

- **OpenAI**: Chat Completions (`OpenAiBackend.kt`), model edytowalny w ustawieniach (domyślnie
  `gpt-5-mini`), `reasoning_effort: low` (wyłączany automatycznie, jeśli model go nie obsługuje).
  Klucz: platform.openai.com → API keys (konto z doładowanymi środkami).
- **Claude**: Messages API przez oficjalne SDK Java (`ClaudeBackend.kt`), `claude-opus-5-5`,
  effort `low`, serwerowy fallback przy odmowie klasyfikatora. Klucz: console.anthropic.com
  (osobne od abonamentu claude.ai).
- Narzędzia i prompt wspólne (`Assistant.kt`); po zmianie dostawcy rozmowa zaczyna się od nowa.
- Narzędzia asystenta: `search_youtube` (2–4 zapytania naraz), `show_results` (wybiera i układa Wyniki),
  `play`, `save` (Moja lista). Zna numerację list, więc rozumie „graj piątkę”.
- Odpowiedź AI jest syntezowana po polsku (systemowy silnik TTS telefonu) do pliku WAV i odtwarzana
  jako pozycja w odtwarzaczu – słychać ją w głośnikach auta, a tekst widać jako tytuł.
- **W aucie**: Wyniki → 🎤 Szukaj głosem (lub przycisk na ekranie odtwarzania). Po sygnale mów.
  AI odpowiada; jeśli nic nie włączyło, po odpowiedzi znów słychać sygnał i można mówić dalej
  („kto czyta dwójkę?”, „zapisz jedynkę”, „graj trójkę”). Rozmowa kończy się, gdy coś zagra
  albo gdy nic nie powiesz.
- **Na telefonie**: pole wyszukiwania wysyła tekst do AI; odpowiedź widać pod polem i słychać.
- Kontekst rozmowy trzymany 15 min od ostatniej wypowiedzi.

Sprawdzone 2026-10-16 na emulatorze z fałszywymi kluczami (OpenAI i Claude): zapytanie dochodzi do API (401 obsłużone),
synteza mowy po polsku i odtworzenie odpowiedzi działają. **Rozmowa z prawdziwym kluczem nie była testowana.**

## Moja lista: głos i filtry

- Numery w komendach („graj dwójkę”, „usuń piątkę”) dotyczą **listy widocznej na ekranie**
  (po filtrze). Komendy nie przełączają zakładki – tylko nowe wyszukiwanie przechodzi na Wyniki.
- Na Mojej liście: „filtruj kryminały”, „pokaż tylko Frasia”, „dłuższe niż 5 godzin”, „niedokończone” –
  lokalnie i od razu (`ListFilters.kt`), z opisów zapisanych pozycji. „Pokaż wszystko” / „wyczyść filtr”
  albo dotknięcie paska „Filtr: …” zdejmuje filtr.
- Opisy (gatunek, autor, lektor, rodzaj) robi AI w tle, raz na pozycję, po zapisaniu (`Tags.kt`,
  `Assistant.describe`). Inne prośby („coś lekkiego na krótką trasę”) idą do AI → `filter_my_list`.
- Auto: na górze zakładki Moja lista „🎤 Mów” (pokazuje aktywny filtr).
- Testy: `ListFiltersTest`, `VoiceCommandsTest`.

## Postęp słuchania i kolejne części

- `Positions.kt`: miejsce, ostatnie słuchanie, prawdziwa długość z odtwarzacza, „wysłuchane”.
- Moja lista: najpierw zaczęte (ostatnio słuchane na górze), potem reszta. Na kartach pasek
  postępu, „45% · zostało 2:10:00” albo „✓ wysłuchane”; w aucie paski i znaczek ukończenia.
- Kliknięcie zaczętej pozycji wznawia od zapamiętanego miejsca.
- `Parts.kt`: „cz. 3”, „część 2/8”, „tom 1”, „part 4” w tytule → po końcu części szuka następnej
  na tym samym kanale, mówi „Część czwarta” i gra. Gdy poprzednia była na Mojej liście, dopisuje
  następną. Testy: `PartsTest` (rozpoznawanie numerów); szukanie na żywo nie było testowane.

## Pobieranie i granie bez zasięgu

- `MediaCache.kt`: jedna pamięć audio w telefonie (SimpleCache, klucz = id pozycji, bo adresy YouTube się
  zmieniają), limit z Ustawień (1/2/5/10 GB, najstarsze usuwane). Wszystko, co zagrało, zostaje w niej.
- `Offline.kt`: „na zapas” – dla „Słuchane teraz” kolejne 2 h / 5 h od bieżącego miejsca (co 10 min,
  tylko Wi-Fi jeśli tak ustawione); „Pobierz całą” – ⬇ na karcie (kółko postępu, potem ✓; ✓ = usuń pobrane).
- Pobieranie w kawałkach po 2 MB: jedno długie zapytanie YouTube dławi do ~30 KB/s, kawałki ~5 MB/s.
- Sprzątanie (`Offline.cleanup`, co 10 min, też bez sieci): wysłuchane – wszystko po 3 dniach;
  zaczęte (bez „cała”) – usuwane fragmenty starsze niż 10 min za bieżącym miejscem (nagłówek pliku zostaje);
  usunięcie z Mojej listy – kasuje wszystko z tej pozycji (chyba że właśnie gra).
- Bez sieci: adres się nie rozwiązuje → odtwarzacz gra z pamięci (`Offline: playing … from the cache`).
- Ustawienia: Zapas w przód (min), Pobieranie na zapas (Wył/2 h/5 h), Tylko Wi-Fi, Limit miejsca, Wyczyść pobrane.
- Pasek postępu (karta i mini-odtwarzacz): zielony = wysłuchane, żółty przed nim = gotowe w przód bez zasięgu
  (karta: pobrane; mini-odtwarzacz: większe z bufora odtwarzacza i pobranego). Pod paskiem
  „45% · zostało: 1:06:20”, niżej na żółto „⬇ zapas: 2:10:00” / „⬇ cała”; „Przypomnij” to przycisk z obwódką.
  W aucie zamiast paska podtytuł dostaje dopisek „⬇ cała” albo „⬇ zapas: 2:10:00” (od 5 min w górę).
- Sprawdzone na emulatorze 2026-10-17: całość 304 MB w ok. 1 min, potem odtwarzanie przy wyłączonym Wi-Fi i danych.

## „Przypomnij, co było”

- `Assistant.recap`: AI streszcza książkę z własnej wiedzy do miejsca słuchania (tytuł + przesłuchany
  czas/%), ostrożnie (~85% punktu), bez spoilerów; gdy nie zna książki lub to podcast – mówi to wprost.
- Wywołanie: głosem („przypomnij”, „co było”, „kim jest …?”, „dlaczego …?”), przycisk ⟲ w mini
  odtwarzaczu, „Przypomnij” na karcie zaczętej książki, przycisk „Przypomnij” na ekranie odtwarzania w aucie.
- Po streszczeniu książka wraca 10 s wcześniej niż była.
- W aucie po ≥3 dniach przerwy: „Minęło N dni. Przypomnieć, co było?” → „tak” = streszczenie,
  cisza/coś innego = gra dalej.
- Nie testowane jeszcze z prawdziwym kluczem na telefonie.

## Wygląd w aucie

Android Auto rysuje ekran sam (szablony Google). Co ustawiamy:
- Zakładki: Moja lista, Szukaj, Czat. Moja lista jako **kafelki z okładkami**, Szukaj i Czat jako listy.
- Moja lista w grupach: „Głosem” (🎤 Mów), „Słuchane teraz” (zaczęte, z **paskiem postępu**), „Do posłuchania”.
  Ta sama kolejność na telefonie, więc numery się zgadzają.
- Okładki podawane autu jako `content://` przez `ArtworkProvider` (pobrane raz do cache);
  ikona mikrofonu renderowana z wektora.
- Przycisk ⏮ na kierownicy = słuchaj.
- Nie mamy wpływu na kolory, czcionki, ekran odtwarzania i skracanie list w czasie jazdy.

## Podgląd auta na PC (Desktop Head Unit) – do zrobienia w domu

1. Android Studio → SDK Manager → SDK Tools → zaznacz **Android Auto Desktop Head Unit Emulator** (~100 MB).
   Albo z wiersza poleceń:
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat" "extras;google;auto"
   ```
2. Telefon: Android Auto → ⋮ → **Start head unit server**.
3. Telefon kablem do PC, potem:
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" forward tcp:5277 tcp:5277
   $exe = "$env:LOCALAPPDATA\Android\Sdk\extras\google\auto\desktop-head-unit.exe"
   Start-Process -FilePath $exe -WorkingDirectory (Split-Path $exe)
   ```
   `Start-Process` daje DHU własne okno konsoli; uruchomiony wprost w terminalu (albo przez
   `cmd /c start` bez katalogu roboczego) mignie i się zamknie.
4. W oknie DHU widać ekran auta; Lektor jest w aplikacjach multimediów.
5. Konsola DHU (okno z `>`): `keycode media_previous` = ⏮ z kierownicy, `help` = lista komend.
   Uwaga: DHU startuje tylko z własną konsolą (bez niej od razu się zamyka).

### Dziennik przycisków z prawdziwego auta

Lektor zapisuje, co przysyła auto (przyciski, połączenia), do pliku, który przetrwa jazdę:
```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell run-as pl.caraudio.lektor cat files/diag.log
```
⏮ (MEDIA_PREVIOUS) i ⏪ (MEDIA_REWIND) włączają słuchanie już na poziomie klawisza, niezależnie od mapowania w aucie.
Przycisk „wstecz/powrót” (strzałka ↩) obsługuje sam Android Auto – aplikacja go nie dostaje.

## Czat z AI

- **Tryb rozmowy w aucie:** zakładka Czat = jeden zielony kafel **Słucham** (+ historia). Trzy kafle
  faz odpadły: stuknięcie zawsze przełącza na ekran odtwarzacza, a folder (zostaje na kafelkach) nie
  dostaje mikrofonu – sprawdzone 2026-10-20, kod za `CHAT_ROOMS = false`. Stuknięcie „Słucham” (albo ⏮)
  zaczyna rozmowę: ekran odtwarzacza „Słucham… mów teraz” z dużym obrazem fazy (zielony mikrofon /
  pomarańczowa klepsydra / niebieski głośnik – Android Auto barwi cały ekran od okładki) (zamiast „Getting your selection”), po ciszy „Myślę…”, potem odpowiedź,
  sygnał i znów słucha. Usługa mikrofonu działa przez całą rozmowę (bez tego Android blokuje dosłuchanie).
  Koniec: cisza po odpowiedzi, „dzięki/koniec/wystarczy…”, albo włączenie książki. „Słucham” w trakcie
  odpowiedzi = przerwij i słuchaj. „Myślę”/„Odpowiadam” muszą być klikalne (Android Auto ukrywa
  nieklikalne kafle) – w trakcie rozmowy nic nie zmieniają, poza nią działają jak „Słucham”.

- **Model czatu w aucie:** przycisk ⇄ na ekranie odtwarzacza w czacie, tylko przy „Słucham… mów teraz”
  i przy czekaniu na kolejne pytanie (przy „Myślę”/„Odpowiadam” schowany – pytanie poszło już do starego
  modelu). Jedno naciśnięcie przełącza podstawowy ⇄ lepszy, nic się nie odtwarza. Android Auto pokazuje
  przycisk tylko jako ikonę, więc nazwa modelu jest w podpisie: „Czat z AI · gpt-5-mini”. Zmiana modelu
  zaczyna rozmowę od nowa (jak zmiana głosem „zmień model na lepszy”).

- Zrzuty ekranu auta z PC: `tools/dhu_driver.ps1` (w tle) uruchamia DHU z konsolą sterowaną plikiem
  `tools/dhu_cmd.txt` (`tap x y`, `keycode media_previous`, `screenshot <plik.png>`); wyjście w `tools/dhu_out.txt`.

- Lokalizacja (`Where.kt`, zwykły LocationManager, bez usług Google): zgoda przy starcie aplikacji
  (można wybrać „przybliżona”). W aucie aplikacja nie ma własnego ekranu, więc miejsce czyta się, gdy
  działa usługa mikrofonu (typ `microphone|location`), i pamięta do pytania w Czacie.
  Miejscowość z Geocodera trafia do promptu Czatu i do `user_location` wyszukiwania (OpenAI i Claude).
  W logu: `Location: Płock (mazowieckie), współrzędne …`. Miejsce wysyłane jest tylko z pytaniem w Czacie.

- Czat i „Przypomnij” mogą szukać w internecie (pogoda, wiadomości, ceny, opisy fabuły książek):
  OpenAI przez Responses API z narzędziem `web_search`, Claude przez `web_search_20260209` (max 3 wyszukiwania).
  W logu: `OpenAI … web answer in N ms, K search(es)`. Linki i znaczniki źródeł są wycinane przed czytaniem.
  Wyszukiwanie kosztuje dodatkowo (OpenAI i Anthropic liczą za każde wyszukiwanie) i wydłuża odpowiedź o kilka sekund.

- **Telefon**: przycisk **Czat z AI** nad Moja lista / Wyniki. Pole wyszukiwania pyta wtedy AI
  („Zapytaj o cokolwiek”), odpowiedź słychać i widać jako dymki; kliknięcie odpowiedzi = odtwórz ponownie.
- **Auto**: trzecia zakładka **Czat** → 🎤 Zapytaj AI. Po odpowiedzi znów sygnał i można dopytać;
  cisza kończy rozmowę. Poniżej ostatnie odpowiedzi (do 20) do odsłuchania.
- Osobna rozmowa od asystenta wyszukiwania (`Assistant.chat`, prompt `CHAT_PROMPT`), bez narzędzi
  i bez internetu (pogoda, wiadomości – AI powie, że nie może sprawdzić).

## Etap 1: YouTube

Źródło: NewPipeExtractor **v0.26.5** (JitPack). Wyszukiwanie zwraca tylko filmy
≥ 2 min, bez shortów i transmisji na żywo.

| Gdzie | Co zrobić | Czego oczekujemy |
|---|---|---|
| Telefon | wpisz np. „Znak czterech audiobook” → Szukaj | lista w „Wyniki”: tytuł, kanał, długość |
| Telefon | kliknij wynik | po 1–3 s gra dźwięk z YouTube |
| Telefon | „Zapisz” przy wyniku | pozycja przechodzi do „Moja lista” |
| Auto | Wyniki → **🎤 Szukaj głosem** (albo przycisk „Szukaj głosem” na ekranie odtwarzania) → po sygnale mów po polsku | podtytuł pokazuje, co usłyszał; wyniki w „Wyniki”, pierwszy od razu gra |
| Auto | lupa Android Auto | ⚠️ idzie przez Asystenta Google z jego językiem – po polsku działa źle, nie używać |
| Auto | „OK Google, puść Znak czterech w Lektor” | szuka i gra pierwszy wynik (to idzie przez Asystenta – tylko test) |
| Auto | przycisk **Szybkość** | 1 → 1,25 → 1,5 → 1,75 → 1× |
| Oba | przerwij w połowie, włącz ponownie tę samą pozycję | wznawia od miejsca przerwania |

Przewijanie: −15 s / +30 s.

### Test na komputerze (bez telefonu)

```powershell
.\gradlew.bat testDebugUnitTest --tests "*YouTubeLiveTest*" -i
```

Sprawdza na żywo: wyszukiwanie, rozwiązanie adresu audio i pobranie pierwszych 64 KB
dokładnie tak, jak robi to odtwarzacz. 2026-10-16: 23 wyniki, HTTP 200, audio/mp4.

### Gdy YouTube przestanie grać

YouTube co jakiś czas zmienia zabezpieczenia. Objaw: wyszukiwanie działa, a odtwarzanie
nie startuje (błąd 403). Rozwiązanie: podbić wersję NewPipeExtractor w
`app/build.gradle.kts` na najnowszą z https://github.com/TeamNewPipe/NewPipeExtractor/releases
i przebudować.
