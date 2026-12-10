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
   - Einfacher 4-Schritte-Ablauf über die bereits eingerichtete KI-API (Google Gemini oder OpenAI-kompatibel):
     1. Wahl zwischen **„Mit Foto“** oder **„Ohne Foto“**
     2. Optional direkte 1-Klick-Kamera, dann schlichtes Textfeld + großer **„Absenden“**-Knopf
     3. Gut lesbare, einfache Antwort im Chat (ohne Markdown-Sonderzeichen)
     4. Unten nur **„Rückfrage stellen“** (behält Chatverlauf & Foto bei) und **„Fertig“** (zurück zum Startbildschirm)
   - Optionale **Google-Suche (Search Grounding)** für aktuelle Fragen in den Admin-Einstellungen aktivierbar

4. **Rezept fotografieren**
   - Sofortige 1-Klick-Kamera → KI-Auswertung → druckbares A4-Rezept-PDF → stiller Versand (E-Mail / Telegram / Webhook) und optional direkter WLAN-Druck (IPP)

5. **Handschrift fotografieren**
   - Eigene Kachel mit demselben 1-Klick-Hintergrund-Ablauf für handgeschriebene Briefe, Notizen, Zettel und Listen

6. **Standbild-Lupe**
   - Sofortige Vollbild-Kamera mit voreinstellbarem Standard-Zoom (**2x**, **3x** oder **5x**), optionalen Zoom-Tasten, Licht-Schalter und **„Bild anhalten / Weiter“** ohne Galerie-Speicherung

7. **Nach Hause (Navigation)**
   - 1 Klick startet die Navigation zur hinterlegten Heimadresse (Zu Fuß, ÖPNV, Auto oder Fahrrad), inkl. direktem Navigationsstart ohne Bestätigungstippen

8. **Anpassbarer Startbildschirm & unauffällige Admin-Einstellungen**
   - Öffnen durch **3 Sekunden gedrückt halten** auf die kleine Versionsnummer ganz unten am Startbildschirm (optional mit Admin-PIN)
   - Kachel-Reihenfolge (▲ / ▼), eigene Bezeichnungen und Ein-/Ausblenden pro Kachel frei konfigurierbar
