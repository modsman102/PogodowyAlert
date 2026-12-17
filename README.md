# Pogodowy Alert

Aplikacja na Androida napisana w Kotlinie i Jetpack Compose. Wyświetla prognozę Open-Meteo dla wybranego miasta lub pozycji telefonu. Na podstawie prognoz godzinowych wylicza alerty o burzach, porywach wiatru i deszczu. Nie są to oficjalne ostrzeżenia IMGW.

## Uruchomienie

1. Sklonuj repozytorium i otwórz jego główny katalog w Android Studio.
2. Zainstaluj Android SDK 35, ustaw JDK 21 dla Gradle i wykonaj synchronizację projektu.
3. Uruchom moduł `app` na emulatorze lub urządzeniu z Androidem 8.0 (API 26) lub nowszym.

### Logowanie przez Firebase

Pogoda, mapa i lokalna baza Room działają bez konfiguracji Firebase. Aby włączyć logowanie, zarejestruj aplikację Android o identyfikatorze `pl.jakub.pogodowyalert` w swoim projekcie Firebase. Włącz metodę Email/Password w Firebase Authentication, umieść pobrany plik `google-services.json` w katalogu `app/` i ponownie zsynchronizuj Gradle. Git pomija ten plik.

### Kompilacja i testy

W Windows uruchom `./gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. W systemach Linux i macOS użyj `./gradlew :app:assembleDebug :app:testDebugUnitTest`. Test integracyjny Firebase wymaga konfiguracji, dostępu do sieci i wylogowanej sesji na urządzeniu testowym.

## Funkcje

Prognozy zapisują się w bazie Room i można do nich wracać bez internetu. Aby usunąć miasto razem z jego prognozą godzinową, wybierz ikonę kosza przy nazwie i potwierdź usunięcie.

### Własne ustawienia alertów

W **Ustawienia → Rodzaje i progi alertów** są niezależne przełączniki:

- **Wiatr:** próg porywów 10–120 km/h, co 5 km/h (domyślnie 60 km/h). Jest to próg porywów godzinowych, a nie zwykłej prędkości wiatru w karcie aktualnej pogody.
- **Burze:** osobny przełącznik, wykrywanie kodów WMO 95/96/99. Prawdopodobieństwo deszczu nie jest traktowane jako prawdopodobieństwo burzy.
- **Deszcz:** osobny przełącznik (domyślnie wyłączony) oraz próg prawdopodobieństwa opadów 10–100%, co 10% (domyślnie 70%). Jednocześnie kod WMO musi wskazywać deszcz, mżawkę lub burzę; sam śnieg albo brak wartości prawdopodobieństwa nie uruchamia alertu.

Ustawienia są zapamiętywane po zamknięciu aplikacji i działają od razu na zapisanej prognozie, również offline. Ekran alertów i powiadomienia korzystają z tych samych reguł. Wyprzedzenie powiadomień nadal wynosi 1–3 h i jest wspólne dla wszystkich wybranych typów zjawisk. Jedna godzina może mieć osobny alert burzy, deszczu i wiatru, jeśli wszystkie te reguły są włączone i spełnione.

Alert pozostaje na liście do końca prognozowanego zjawiska. Kolejne godziny tej samej burzy, deszczu lub wiatru tworzą jedno zdarzenie. Aplikacja informuje o braku alertów na najbliższą dobę tylko wtedy, gdy ma prognozę na pełne 24 godziny. Po wygaśnięciu prognozy nadal można sprawdzić ostatni zapis i jego datę.

### Mapa i powiadomienia

- Zakładka **Mapa** pokazuje mapę OpenStreetMap z przesuwaniem, powiększaniem i podpisem źródła. Nie wymaga klucza Google Maps.
- Niebieska kropka pokazuje pozycję odebraną z Android LocationManager; większy pomarańczowy okrąg wskazuje współrzędne wybranej prognozy. Przy tych samych współrzędnych okrąg otacza kropkę, dzięki czemu oba oznaczenia są widoczne. **Pokaż oba punkty** dopasowuje widok do obu lokalizacji. Miasto wybrane ręcznie nie jest przedstawiane jako pomiar GPS.
- Aktualizacja pozycji podczas korzystania z mapy, współrzędne do pięciu miejsc po przecinku, dokładność odczytu i jego czas. Mapa centruje się przy zmianie pozycji; przycisk **Wyśrodkuj** wraca do odczytu telefonu po ręcznym przesunięciu.
- **Pogoda tutaj** pobiera prognozę dla odebranych współrzędnych. Taka prognoza zapisuje się w dotychczasowej bazie Room i pozostaje dostępna offline.
- Aplikacja obsługuje dokładną i przybliżoną lokalizację. GPS działa na mapie oraz na pozostałych ekranach w trybie **Moja lokalizacja**. Odczyt zatrzymuje się po schowaniu aplikacji.
- **Ustawienia → Powiadomienia** włącza ostrzeżenia Androida o burzy, porywach wiatru i deszczu zgodnie z filtrami i wyprzedzeniem 1–3 h. Włączenie wymaga zgody systemu na Androidzie 13+.
- WorkManager sprawdza prognozę w tle okresowo (interwał 15 min, przy dostępnym internecie). Używa ostatniego wybranego miejsca, nie śledzi GPS w tle. Android może opóźniać zadania przez oszczędzanie baterii, więc nie jest to alarm gwarantowany dokładnie na określoną minutę.
- Identyfikator zjawiska chroni przed ponownym wysłaniem tego samego ostrzeżenia przy kolejnym odświeżeniu. Nie wysyłamy alertów z nieaktualnej prognozy offline.

## Demonstracja GPS na emulatorze

### Poprawka automatycznego GPS i punktu prognozy

„Pogoda tutaj” włącza tryb **Moja lokalizacja**. Pozycja telefonu aktualizuje się automatycznie podczas używania aplikacji, także na ekranie pogody. Po przemieszczeniu ponad 100 m prognoza jest automatycznie odświeżana, z limitem jednego zapytania co 15 sekund. Wybór zwykłego miasta wyłącza podążanie prognozy za telefonem. Po schowaniu aplikacji GPS jest zatrzymywany; zadanie w tle sprawdza ostatnie wybrane współrzędne.

Pomarańczowy okrąg oznacza teraz **współrzędne siatki zwrócone przez Open-Meteo**, nie współrzędne telefonu przekazane w zapytaniu. To prognoza modelowa, nie wskazanie stacji pomiarowej. Wartości telefonu i „Punkt API” mogą się różnić. Stare dane offline bez tych metadanych nie mają zmyślonego punktu siatki — należy je odświeżyć.

W bazie jest tylko jeden nadpisywany wpis „Moja lokalizacja”. Migracja 1 → 2 scala stare wpisy GPS, zachowuje najnowszą prognozę i pozostawia zwykłe zapisane miasta. Punkt siatki również jest zapisywany w bazie.

Potwierdzono testami: migrację i zachowanie godzin prognozy, jeden klucz zapisu GPS niezależnie od współrzędnych oraz odrębne współrzędne zapytania i odpowiedzi API. Na emulatorze sprawdzono automatyczną zmianę Kutno → Warszawa bez „Ponów odczyt” i bez ponownego „Pogoda tutaj”.

1. Uruchom aplikację, otwórz **Mapa** i kliknij **Zezwól na lokalizację**. Wybierz **Precise / Dokładna** oraz **While using the app / Podczas używania aplikacji**.
2. W oknie emulatora kliknij **… (Extended controls) → Location**.
3. Ustaw punkt i kliknij **Set location**. Przykładowe punkty:
   - Kutno: szerokość **52.23064**, długość **19.36409**.
   - Warszawa: szerokość **52.22970**, długość **21.01220**.
4. Porównaj współrzędne w aplikacji z ustawionymi w emulatorze. Niebieski znacznik powinien przemieścić się po zmianie punktu.
5. Kliknij **Pogoda tutaj**. Aplikacja przejdzie do prognozy o nazwie **Moja lokalizacja**.

Na fizycznym telefonie używane są dane dostawców lokalizacji urządzenia. Pierwszy odczyt może potrwać; dokładna lokalizacja GPS zwykle działa najlepiej na zewnątrz. Przy zgodzie tylko przybliżonej dokładność jest mniejsza i zależy od dostępnego dostawcy.

## Offline i brak lokalizacji

GPS nie wymaga internetu, ale świeże kafelki mapy i prognoza wymagają połączenia. Bez internetu mapa korzysta tylko z wcześniej pobranych kafelków; puste obszary nie oznaczają błędu GPS. Współrzędne i dokładność odczytu można sprawdzać niezależnie od mapy.

Odmowa uprawnień nie blokuje ręcznego wybierania miast. Przy wyłączonej lokalizacji otwórz **Ustawienia lokalizacji Androida**. Przycisk **Ponów odczyt** ponawia subskrypcję. Na mapie pozostaje czas ostatniego pomiaru; **Pogoda tutaj** jest dostępna dla odczytu młodszego niż dwie minuty.

## Weryfikacja

- Kompilacja i 20 testów lokalnych zakończyły się powodzeniem. Android Lint nie wykrył błędów.
- Na Pixel 8 Pro / Android 17 sprawdzono pytanie o zgodę i stan aplikacji bez przyznanego uprawnienia.
- Wysłano do emulatora dwa różne punkty GPS: aplikacja odebrała dokładne współrzędne obu i poprawnie przełączyła prognozę na lokalizację urządzenia.
- Mapa została obejrzana na emulatorze: kafelki OpenStreetMap są widoczne.
- Test Androida sprawdził rzeczywiste wyświetlenie powiadomienia i brak duplikatu. Test usuwa własne powiadomienie i przywraca wcześniejsze preferencje.
- Testy na fizycznym telefonie i długotrwałe działanie harmonogramu przy oszczędzaniu baterii pozostają do sprawdzenia na docelowym urządzeniu.

## Pliki

- `DeviceLocation.kt`: odczyt lokalizacji i obsługa dostawców Androida.
- `LocationScreen.kt`: uprawnienia, cykl życia, mapa osmdroid i znaczniki.
- `AlertNotifications.kt`: kanał powiadomień, blokada duplikatów i Worker.
- `AppStore.kt`: wspólny stan GPS, pogody, preferencji i sesji.
- `NotificationTest.kt`: test Androida dla powiadomień.

Mapa: © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright). Kafelki zapisują się tylko w prywatnej pamięci podręcznej aplikacji, bez pobierania całych obszarów na zapas.
