# Oma-Helfer (Android)

Eine extrem einfache, ruhige Android-App für den Alltag mit großen Schaltflächen, ohne Menüs, ohne unnötige Meldungen und mit automatischer Rückkehr zum Startbildschirm.

## Funktionen

1. **Neuer Kontakt**
   - Direkte Eingabe von **Name**, **Telefonnummer**, **E-Mail** und **Adresse**
   - Speichert direkt in den Android-Kontakten (Zielkonto wählbar) und merkt sich Kontakte mit Telefonnummer lokal für die WhatsApp-Kachel

2. **WhatsApp schreiben**
   - **Standard-Modus:** 1 Klick öffnet sofort den WhatsApp-Chat mit dem zuletzt über die App gespeicherten Kontakt
   - **Listen-Modus (in den Einstellungen umschaltbar):** Zeigt die zuletzt gespeicherten Kontakte als große Auswahlliste

3. **Frag die KI**
   - Einfacher 4-Schritte-Ablauf: **„Mit Foto“** oder **„Ohne Foto“** → Kamera/Textfeld → große, ruhige Antwort ohne Markdown → **„Rückfrage stellen“** oder **„Fertig“**
   - Nutzt automatisch das **3-Stufen-API-Fallback** (inkl. optionaler Google-Suche bei Gemini-Stufen)

4. **Rezept fotografieren & Handschrift fotografieren**
   - Zwei separate Kacheln mit sofortiger 1-Klick-Kamera
   - Hintergrund-Pipeline (`WorkManager`) mit **3-Stufen-API-Fallback** → druckbares A4-PDF → stiller Versand (E-Mail / Telegram / Webhook) und optional direkter WLAN-Druck (IPP)

5. **3-Stufen-KI-Fallback (automatisch & unsichtbar für Oma)**
   - **Stufe 1:** Haupt-API (z. B. Google Gemini Flash)
   - **Stufe 2 (optional):** Zweites Modell beim selben Anbieter (z. B. Flash-Lite)
   - **Stufe 3 (optional):** Fallback-Anbieter mit eigenem Key (1-Klick-Presets für **OpenRouter `openrouter/free`**, **Mistral** oder zweiten Gemini-Key)
   - Bei Rate-Limits (`HTTP 429`), Überlastung (`HTTP 503/5xx`) oder Fehlern springt die App automatisch zur nächsten Stufe weiter

6. **Standbild-Lupe**
   - Sofortige Vollbild-Kamera mit voreinstellbarem Standard-Zoom (**2x**, **3x** oder **5x**), optionalen Zoom-Tasten, Licht-Schalter und **„Bild anhalten / Weiter“** ohne Galerie-Speicherung

7. **Nach Hause (Navigation)**
   - 1 Klick startet die Navigation zur hinterlegten Heimadresse (Zu Fuß, ÖPNV, Auto oder Fahrrad), inkl. direktem Navigationsstart ohne Bestätigungstippen

8. **Anpassbarer Startbildschirm & unauffällige Admin-Einstellungen**
   - Öffnen durch **3 Sekunden gedrückt halten** auf die kleine Versionsnummer ganz unten am Startbildschirm (optional mit Admin-PIN)
   - Kachel-Reihenfolge (▲ / ▼), eigene Bezeichnungen und Ein-/Ausblenden pro Kachel frei konfigurierbar
