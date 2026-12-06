# Menüfreigabe importieren

Der Admin-Befehl `/vadmin menus import ID` benötigt `vystorm_core.admin` und aktivierte Dateimenüs. Die ID ist die öffentliche 22-stellige Kennung aus der Antwort auf `POST /api/editor/shares`. Der Geräte-Bestätigungscode des Browsers hat eine andere Aufgabe.

## Beim Anlegen der Freigabe

Der Uploader legt eine Freigabe der Art `menu` an. Er speichert die HTTPS-Origin der Website und das erhaltene `pullSecret` in zwei Zeilen in `plugins/vystorm_core/editor-shares/ID.pull`, lesbar nur für das Serverkonto. Dieselbe Origin muss der Betreiber in `menus.share-origin` eintragen. Das Bearbeitungsgeheimnis gehört in den Browser-Link. Das Abholgeheimnis bleibt beim Server. Bei aktivierter IP-Bindung erfolgt der Abruf von derselben Adresse wie der Upload. Für ein neues Gerät benutzt der Uploader den vorhandenen Approve-Endpunkt.

Der Patch implementiert das Abholen. Ein Uploader kann auch der Referenz-Client der Website sein. Ohne lokalen Abholschein genügt die Kennung allein nicht.

## Prüfen und übernehmen

1. Im Browser speichern. Im Spiel `/vadmin menus import ID` eingeben. Core holt den Stand mit dem Abholgeheimnis über HTTPS und prüft das Menü mit dem Dateilader.
2. Zieldatei, Konsolenbefehle für beide Maustasten und deren Bedingungen prüfen. Der angezeigte Bestätigungsbefehl bindet die abgerufene Datei und den vorhandenen lokalen Inhalt. Eine Änderung erfordert eine neue Prüfung.
3. Bestätigen. Core schreibt zuerst eine temporäre Datei im Menüordner, ersetzt das Ziel atomar und lädt die Menüs neu. Nach erfolgreichem Laden löscht Core die abgerufene Revision mit `DELETE` und `If-Match`. Unterstützt die Website bedingtes Löschen (Feld `conditionalDelete`) noch nicht, oder wurde inzwischen erneut gespeichert, bleiben Freigabe und Abholschein erhalten.
