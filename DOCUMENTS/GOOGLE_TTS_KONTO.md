# Głos Google (Chirp 3 HD) – zakładanie konta i klucza

Lektor czyta własne książki głosami Google Cloud Text-to-Speech. Potrzebny jest
**klucz API z prywatnego projektu „Lektor”** – nie z projektów Tugio.

> **Zasada nr 1:** w konsoli Google Cloud na górze strony (obok logo) jest wybór
> projektu. Konsola otwiera ostatnio używany projekt – często Tugio.
> **Przed każdym krokiem sprawdź, czy na górze jest `Lektor`.**

Wszystko klikasz sam; kartę i dane wpisujesz sam.

---

## 1. Nowy projekt „Lektor”

1. Wejdź na https://console.cloud.google.com (prywatne konto Google).
2. Kliknij wybór projektu na górze → **Nowy projekt** (*New project*).
3. Nazwa: `Lektor`. Organizacja: **Brak organizacji** (*No organization*), jeśli pyta.
4. **Utwórz**. Po chwili wybierz `Lektor` w wyborze projektu na górze.

## 2. Osobne rozliczenie (karta wirtualna)

1. Menu ☰ → **Płatności** (*Billing*).
2. Jeśli pokaże, że projekt jest połączony z kontem rozliczeniowym Tugio – **nie zostawiaj tego**:
   *Zarządzaj kontami rozliczeniowymi* → **Utwórz konto** (*Create account*).
3. Nazwa konta rozliczeniowego np. `Lektor prywatne`, typ: **osoba prywatna**.
4. Wpisz **kartę wirtualną z niskim limitem** (np. 20 zł) – nawet przy błędzie nic więcej nie zejdzie.
5. Połącz projekt `Lektor` z tym nowym kontem rozliczeniowym
   (*Billing → My projects → Lektor → Change billing*).

Nowe konto zwykle dostaje okres próbny z kredytem; w trakcie próby Google nic nie pobiera,
dopóki sam nie przełączysz konta na płatne. Darmowy miesięczny limit TTS działa też potem.

## 3. Alert budżetu

1. **Płatności → Budżety i alerty** (*Budgets & alerts*) → **Utwórz budżet**.
2. Zakres: tylko projekt `Lektor`.
3. Kwota: `5 zł` (albo mniej). Progi: 50 %, 90 %, 100 % – mail na Twój adres.

(Alert tylko powiadamia, nie blokuje – blokuje limit karty i bezpiecznik w Lektorze.)

## 4. Włączenie usługi Text-to-Speech

1. Sprawdź: na górze `Lektor`.
2. Menu ☰ → **Interfejsy API i usługi → Biblioteka** (*APIs & Services → Library*).
3. Wyszukaj **Cloud Text-to-Speech API** → **Włącz** (*Enable*).

## 5. Klucz API (ograniczony)

1. Sprawdź: na górze `Lektor`.
2. **Interfejsy API i usługi → Dane logowania** (*Credentials*) →
   **Utwórz dane logowania → Klucz API** (*Create credentials → API key*).
3. Kliknij nazwę nowego klucza (edycja) i ustaw:
   - Nazwa: `Lektor telefon`.
   - **Ograniczenia aplikacji** → *Aplikacje na Androida* → *Dodaj*:
     - nazwa pakietu: `pl.caraudio.lektor`
     - odcisk SHA-1: `31:0E:B1:CE:AE:8C:F2:D4:38:9A:D4:C0:3E:54:89:F7:5D:1F:9F:18`
   - **Ograniczenia interfejsu API** → *Ogranicz klucz* → zaznacz tylko **Cloud Text-to-Speech API**.
4. **Zapisz**. Skopiuj klucz (zaczyna się od `AIza…`).

Z tymi ograniczeniami klucz działa tylko w Lektorze z tego komputera i tylko do mowy –
wyciągnięty z telefonu do niczego innego się nie przyda.

## 6. Klucz w Lektorze

Telefon → Lektor → zębatka → *Głos lektora (Książki)* → **Google (chmura)** →
wklej klucz w pole „Klucz Google TTS” → **Zapisz**.

Klucza nie wysyłaj na Slacka ani mailem; jeśli wycieknie – w *Dane logowania* usuń go i utwórz nowy.

---

## Jak Lektor oszczędza limit

- Każde zdanie generuje się **raz** i zostaje w telefonie (przewijanie i ponowne słuchanie nic nie kosztuje).
- **Wi-Fi:** w tle generuje się cała książka. **Komórka:** około rozdziału do przodu.
- Brak zasięgu i brak zapasu → chwilowo czyta głos zapasowy (systemowy).
- **Licznik znaków w miesiącu:** przed przekroczeniem darmowego limitu Lektor przestaje
  wysyłać zapytania i czyta głosem zapasowym.

Głosy (wybrane po odsłuchu 2026-12-12): Algieba, Charon, Enceladus, Puck (męskie), Despina (kobiecy).
