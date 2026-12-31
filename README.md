# EuroNav (Android)

Offline navigáció Euro Truck Simulator 2-höz. Natív Kotlin + Jetpack Compose.

## APK készítése GitHubon
Minden `main` ágra feltöltés lefordítja az appot (Actions → Build Android APK).
A kész `EuroNav-APK` a futás oldalának alján tölthető le (zip, benne az `app-debug.apk`).

A debug APK aláírása futásonként más, ezért frissítés előtt a régit el kell távolítani.

## Használat
1. PC-n indítsd el a Windows-hidat; mellette a `tiles` mappa (ts-map export).
2. A telefon ugyanazon a Wi-Fi-n legyen.
3. Az appban add meg a PC IP-címét.

## Ami még hiányzik
Útvonal vonala, manőverek, hang, épületek, lámpák. Ezekhez a térképadat-generátor kell.
