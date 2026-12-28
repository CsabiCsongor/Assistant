# Asszisztens (Android APK)

Személyes, autonóm Android Asszisztens alkalmazás prompt-alapú háttérfeladatokkal, telefonos Jegyzetek integrációval, Google fiók (Gmail, Naptár, Sheets, Drive, Tasks) támogatással, interaktív értesítésekkel és Xiaomi Dynamic Island buborékkal.

## Főbb funkciók

- **Chat & Hangvezérlés**: Magyar beszédfelismerés és hangos válasz (TTS), rövid (utolsó 6 üzenetes) fókuszált kontextussal.
- **Prompt-alapú Feladatok**: Írj be egy természetes mondatot (pl. *„Ha a Pólus közelében vagyok, küldjön egy értesítést”*), az Asszisztens automatikusan beállítja és figyeli. Minden feladat külön BE/KI kapcsolóval vezérelhető.
- **Telefon saját Jegyzetek alkalmazása**: Közvetlen olvasás és automatikus szinkronizálás a telefon Jegyzetek alkalmazásából (Xiaomi Jegyzetek / Google Keep / Samsung Notes).
- **Google Fiók (OAuth 2.0 PKCE)**: Gmail, Google Naptár, Google Sheets, Google Drive és Google Tasks elérés.
- **Interaktív értesítések & Xiaomi Dynamic Island**: Közvetlen válaszadás (*Válasz*), feladat szüneteltetése (*Szünet*), HyperOS fókusz értesítés és interaktív felső Dynamic Island buborék.

## APK

- Telepíthető APK: `Asszisztens.apk`
- Újrafordítás: `./build_apk.sh testDebugUnitTest assembleRelease`
