# AniBox-Hilfe für die TV- und Handy-App (Deutsch). Gleiche Themen, Gruppen und Bildschirme wie en.md.
# Knöpfe dieser App heißen hier wie in der deutschen App; Knöpfe von AniBox auf dem PC und von Plex Web
# stehen auf Englisch, so wie sie dort heißen. Format: siehe en.md.

# group start | Erste Schritte
# group watching | Schauen
# group channels | Sender
# group away | Unterwegs
# group shield | Die Shield
# group lists | Listen und Plex
# group fix | Wenn etwas nicht klappt

## start | So fängst du an
group: start
screens: home, setup
words: anfang start einrichten verbinden sync ordner qr code pc willkommen
> Dein Sync-Ordner entsteht auf diesem Gerät von selbst. Dann verknüpfst du es mit deinen anderen AniBox-Geräten oder liest die Festplatten, die hier angeschlossen sind.
1. AniBox öffnen. Der Sync-Ordner liegt schon im Speicher dieses Geräts; du musst dafür nichts wählen. Später verschieben: **Einstellungen → Geräte und Verknüpfung → Sync-Ordner → Ändern…** -> settings
2. Mit dem PC oder anderen Geräten verknüpfen: im selben WLAN stehen sie als **Verknüpfen mit …** (beide Bildschirme zeigen dieselben 6 Ziffern), oder tipp den 6-stelligen Code eines Geräts ein. -> settings
3. [tv] Festplatten an dieser Shield: **Die Festplatten an diesem Gerät nutzen** → die Ordner ankreuzen, die Bibliotheken sind, oder **Aus einem Ordner wählen…** und darin mehrere auf einmal ankreuzen → **Speichern** → **Jetzt lesen**.
4. Deine Serien erscheinen auf **Start** und in der **Bibliothek**. -> home
- [tv] Beim ersten Mal fragt Android nach **Zugriff auf alle Dateien** für AniBox. Ohne ihn lassen sich die Festplatten nicht lesen.
- Nichts wird gelesen, bevor du **Jetzt lesen** drückst, und nichts wird für dich angekreuzt.
- [tv] Mit der Fernbedienung: **Links** öffnet von überall das Seitenmenü, **Rechts** geht zurück, wo du warst. Auf **Start** geht **Zurück** erst ins Menü; ein zweites Zurück schließt AniBox.
- Älteres AniBox am PC (vor 1.82)? Das braucht noch einen geteilten Sync-Ordner: **QR-Code scannen**, **Text des Codes einfügen** oder **Selbst eintippen**, dann einmal Benutzername und Passwort der Freigabe.
- Das Passwort bleibt auf diesem Gerät, verschlüsselt mit einem Schlüssel, den nur dieses Gerät hat. Es kommt nie in den Sync-Ordner.
see: sync, homebase, away, link

## settings | Dich in den Einstellungen zurechtfinden
group: start
screens: settings
words: einstellungen optionen gruppen suchen finden werkzeuge erweitert
> Die Einstellungen haben dieselben 8 Gruppen wie AniBox am PC, in derselben Reihenfolge, dazu Werkzeuge und Reparaturen.
1. [phone] **Einstellungen** öffnet mit einem kurzen Stand (Bibliothek, Sync-Ordner, Link, Update), **Einstellung suchen** und den Gruppen. Tipp eine Gruppe an, um ihre Seite zu öffnen; Zurück bringt dich zurück. -> settings
1. [tv] **Einstellungen** zeigt die Gruppen links. Mit hoch und runter wählst du eine; Rechts geht in ihre Seite, Links wieder zurück. -> settings
2. **Bibliothek**: der Sync-Ordner und Jetzt abgleichen, und die Bibliothek auf diesem Gerät. **Sperren**: eine Sperre pro Bibliothek.
3. **Anschauen**: Profile, der Player (**Sprungweite**, **Gleichmäßige Lautstärke**), Sprachen und Untertitel (mit Aussehen der Untertitel), Überspringen und der spoilerfreie Modus.
4. **Geräte und Verknüpfung**: der Name dieses Geräts, Handy oder PC verbinden, deine verknüpften Geräte, Teilen und **Erweitert** (Schlüssel, Höchstzahl, Treffpunkt, Adressen, Passwörter der Freigaben vergessen).
5. **Fernseher**: deine Sender in Plex, Untertitel im Bild und Filmabend (nur wo sie gehen). **Serien-Infos**: Bilder, Infodateien (NFO) und Wo streamen.
6. **Konten und Plex**: MyAnimeList, AniList, Plex und Untertitel-Seiten. **AniBox**: das Aussehen, **Neuere und erweiterte Einstellungen zeigen**, Updates und Über.
7. **Werkzeuge und Reparaturen**: Meine Einrichtung prüfen, Erster Test, **Gerätetests**, **Ganzer Test**, Klappt etwas nicht?, **Berichte mit meinen Geräten teilen**, Verlauf der Änderungen und Auf Neuinstallation zurücksetzen.
- Eine Gruppe, die auf diesem Gerät nichts hat, fehlt (auf dem Handy gibt es zum Beispiel keine Gruppe Fernseher).
- Jeder Teil einer Seite ist eine geschlossene Zeile mit einer kurzen Zeile, was drin ist: Tipp sie an (oder drück OK), um sie zu öffnen oder zu schließen. AniBox merkt sich, welche du offen gelassen hast.
- Mit großer Schrift oder großer Anzeige (oder langen deutschen Wörtern) bleiben die Wörter in Beschriftungen und Titeln ganz: eine Beschriftung wird stattdessen etwas kleiner, und ein langes deutsches Wort wird an einer Silbe mit Bindestrich getrennt.
see: start, checksetup

## link | Handy, Shield und PC verbinden
group: start
screens: setup, settings
words: verbinden koppeln code qr wlan finden shield pc handy ordner auswählen laufwerk
> AniBox auf der Shield, deine Handys und der PC finden sich in deinem WLAN, solange sie offen sind.
1. Auf dem Gerät, das die Bibliothek schon hat: **Einstellungen → Geräte und Verknüpfung → Handy oder PC verbinden** zeigt einen QR-Code, Name, Adresse und einen 6-stelligen Code.
2. [phone] In der Einrichtung unter „In deinem WLAN gefunden“ **Bibliothek von … nutzen** tippen, den QR-Code scannen oder den Code eintippen. Ein Gerät ohne Bibliothek zeigt **Mit … verknüpfen**: Das verknüpft nur die beiden.
2. [tv] In der Einrichtung **Die Festplatten an diesem Gerät nutzen** wählen, oder **Ordner auswählen**, um Laufwerk und Ordner mit der Fernbedienung zu wählen.
3. [phone] Nur das Passwort der Freigabe wird einmal gefragt. Falscher Ordner? **Ordner auswählen** zeigt die Ordner der Freigabe.
- Ein Tipp: im selben Netz **Mit … verknüpfen** neben einem Gerät antippen. Dort erscheint **Mit … verknüpfen?** mit 6 Ziffern; drück auf diesem Bildschirm **Annehmen**, wenn beide dieselben Ziffern zeigen. Ältere Versionen brauchen weiter ihren Code.
- Nicht im selben Netz? **Einstellungen → Geräte und Verknüpfung → Erweitert → Von überall verknüpfen**: **Code für 10 Minuten zeigen** auf einem Gerät, den 12-stelligen Code auf dem anderen eingeben, in jedem Netz. Bis du drückst, ist es aus, und er gilt einmal. Beide im Mobilfunk oder hinter strengen Routern? Verknüpfe sie einmal zu Hause.
- Unter **Einstellungen → Geräte und Verknüpfung**: **Umbenennen** ändert, wie deine anderen Geräte dieses nennen. **Wenn ein anderes Gerät verknüpfen will**: **Mich fragen** oder **Immer annehmen**. Immer annehmen gilt nur zu Hause (ein markiertes Netz, an seinem Router erkannt) und nur für Geräte darin; **10 Min. überall annehmen** hebt das für 10 Minuten auf (auch für Fremde im Hotel- oder Café-WLAN). Zwei Geräte, die beide schon eigene verknüpfte Geräte haben, verknüpfen sich nicht miteinander: erst auf einem **Link verlassen**.
- **Einstellungen → Geräte und Verknüpfung → Erweitert → Link verlassen**: **Meinen verknüpften Geräten sagen, dass sie dieses vergessen** (angehakt) gibt ihnen einen neuen Link-Schlüssel ohne dieses Gerät, so kann es nicht von selbst zurück. Ein Gerät, das die Schlüssel verwaltet, gibt diese Rolle zuerst ab. Nach einer Neuinstallation neu verknüpft? Der alte Eintrag mit demselben Namen zählt nicht bei **Höchstens verknüpfte Geräte**; entferne ihn mit **Altes …? Entfernen**.
- **Dieses Gerät verwaltet die Schlüssel**: Nur der Schlüsselverwalter kann einen neuen Link-Schlüssel ausgeben oder ein Gerät entfernen. Beim Einschalten wird zuerst gefragt: der Schlüsselverwalter, oder solange es keinen gibt, der PC, der zuerst im Link war, dann das Shield, dann das Handy, mit dem sich die anderen verknüpft haben, bekommt **Annehmen / Ablehnen** mit 6 Ziffern, die beide Bildschirme zeigen. Dieses Gerät selbst wird sofort Schlüsselverwalter.
- Der Schlüsselverwalter ist endgültig weg (deinstalliert, kaputt)? Wenn er 7 Tage nicht verbunden war, fragt **Einstellungen → Geräte und Verknüpfung → Erweitert → … nicht mehr als Schlüsselverwalter nutzen** deine anderen Geräte; jedes nimmt auf seinem eigenen Bildschirm mit 6 Ziffern an. Dann wird der alte Verwalter entfernt und kein Gerät verwaltet mehr die Schlüssel. Ein verknüpftes Gerät, das 30 Tage nicht verbunden war, zeigt **Nicht mehr gesehen seit … Entfernen?**; nichts wird von selbst entfernt.
- **Einstellungen → Geräte und Verknüpfung → Erweitert → Höchstens verknüpfte Geräte**: so viele Geräte darf dein Link höchstens haben (am Anfang keine Grenze). Ist er voll, können sich keine neuen Geräte verknüpfen; schon verknüpfte bleiben immer. Festgelegt vom Schlüsselverwalter; ohne ihn vom PC, der zuerst im Link war, dann vom Shield, dann vom Handy, mit dem sich die anderen verknüpft haben.
- Schon eingerichtet? **Einstellungen → Geräte und Verknüpfung → Handy oder PC verbinden → Mit einem anderen Gerät verknüpfen**: den Code vom anderen Bildschirm eintippen. Eine Bibliothek braucht dafür keines der beiden Geräte. In der Einrichtung zeigt **Handy oder PC verbinden** den eigenen Code dieses Geräts für die anderen.
- **Einstellungen → Geräte und Verknüpfung → Automatisch verknüpfen → Geräte mit meinem Plex-Konto verknüpfen**: Melde dich auf jedem Gerät einmal bei Plex an (das fügt „AniBox Link“ unter Plex → Autorisierte Geräte hinzu). Geräte mit demselben Plex-Konto verknüpfen sich dann im selben WLAN von selbst, mit einem Hinweis. Nur der Besitzer des Kontos zählt, keine Plex-Home-Mitglieder oder verwalteten Nutzer. Ein Gerät, das aus den Autorisierten Geräten entfernt wurde, zeigt **Entfernen?**; nichts wird von selbst entfernt.
- **Deine AniBoxen in Tailscale**: Der PC findet dieses Gerät in deinem Tailscale-Netz von selbst (von überall) und verknüpft es mit einem Tipp. Auf diesem Gerät lässt **Einstellungen → Geräte und Verknüpfung → Automatisch verknüpfen → Meine Geräte über Tailscale finden → Tailscale-Schlüssel hinzufügen** (ein Schlüssel nur zum Lesen: Tailscale-Admin-Seite → Settings → Trust credentials → Credential → OAuth, Devices → Core: nur Read) es sie selbst finden. Füge ihn am Handy ein; die Shield braucht keinen. Geräte, die aus dem Tailscale-Netz von jemand anderem freigegeben sind, bleiben außen vor.
- **Andere Wege zum Verknüpfen** (in Handy oder PC verbinden): den Code eines anderen Geräts eintippen, für eines, das nicht in deinem WLAN oder Tailscale-Netz ist, oder ein älteres AniBox.
- **Mein Tailscale-Netz zählt als Zuhause**: Immer annehmen nimmt auch ein Gerät an, das über Tailscale fragt. Handy und Shield können ein Gerät, das dir jemand freigegeben hat, nicht unterscheiden; schalte es also nur ein, wenn du keine freigegebenen Geräte angenommen hast.
- QR-Code und Code sagen nur, wo die Bibliothek liegt, nie ein Passwort.
- Nicht gesehen werden? Schalte unter **Einstellungen → Geräte und Verknüpfung** **Dieses Gerät deinen anderen Geräten zeigen** aus.
- Seit 0.60: ein Feld nimmt einen 6-stelligen oder 12-stelligen Code, und Schlüsselhüter, Max. verknüpfte Geräte, Immer annehmen und der Tailscale-Schlüssel liegen unter **Erweitertes Verknüpfen** (es öffnet sich von selbst, wenn davon etwas eingestellt ist). **Verknüpfung prüfen** testet die Verknüpfung und nennt das eine, was zu beheben ist; am Handy bietet es die **Akku**-Einstellungen an, weil Akkusparen die Verknüpfung im Hintergrund stoppen kann.
- Ein Gerät, das du **entfernst** (oder verlässt), bleibt entfernt, auch wenn es im selben Plex-Konto angemeldet ist. Von Hand oder per Code wieder verknüpfen holt es zurück.
- Zwei Geräte mit verschiedenen AniBox-Link-Versionen: **Verknüpfung prüfen** sagt, welches älter ist („Dieses Gerät hat ein älteres AniBox, aktualisiere es“ oder „<Name> hat ein älteres AniBox“).
- Ein verknüpftes Gerät, das aus oder unterwegs ist, wird alle 30 Sekunden gesucht; wenn du AniBox öffnest oder das Netzwerk wechselst, sucht es sofort wieder.
see: start, addresses

## friends | Mit Freunden teilen
group: start
screens: settings
words: teilen freund gast einladen code annehmen entfernen mit mir geteilt zusammen schauen leihen
> Teile dieses Gerät mit EINEM Gerät eines Freundes, ohne es mit deinen anderen Geräten zu verbinden: **Einstellungen → Geräte und Verbindung → Mit Freunden teilen**.
1. **Dieses Gerät teilen…**: kreuze die Bibliotheken an, die dein Freund sehen darf, dann **Code erstellen**. Er gilt 10 Minuten und für ein Gerät. Schick ihn deinem Freund. -> settings
2. Dein Freund tippt den Code (oder scannt ihn) unter **Mit mir geteilt** in seinem AniBox ein, in jedem Netz.
3. Sein Gerät erscheint hier mit "möchte beitreten": drück **Annehmen**. Vorher wird nichts herausgegeben.
- Er sieht nur die angekreuzten Bibliotheken: keine anderen Geräte, keine Einstellungen, keine deiner Gesehen-Markierungen. Seine eigenen Markierungen bleiben auf seinem Gerät.
- **Ändern** wählt andere Bibliotheken, **Entfernen** beendet es sofort. Deine eigene Verbindung bleibt, wie sie ist.
- Was Freunde mit dir teilen: **Öffnen** zeigt ihre Serien und spielt sie ab; dazu muss ihr Gerät an sein. **Entfernen** nimmt es von diesem Gerät.
- Der Code ist der Nachweis, wie bei Von überall verbinden: schick ihn nur dem Freund, den du meinst.
- Seit 0.60: eine Freigabe kann nach 7, 30 oder 90 Tagen enden (oder nie), jede Zeile zeigt, wann der Freund zuletzt verbunden war, eine Freigabe gilt nur für das Gerät, das den Code genommen hat, und Freigaben ruhen, solange AniBox Link aus ist. Ein mit 0.59 gemachter Code muss neu gemacht werden.
see: link

## sharing | Wer jede Bibliothek sieht und spielt
group: start
screens: settings, show
words: teilen geteilt mit nur dieses gerät meine geräte freunde spielt von laufwerk passwort dateien freigabe verbergen
> Jede Bibliothek dieses Geräts wählt, wer sie sieht: **Einstellungen → Bibliothek → Geteilt mit**.
1. **Nur dieses Gerät**: deine anderen Geräte zeigen und spielen sie nicht. -> settings
2. **Meine Geräte**: deine verknüpften Geräte zeigen und spielen sie, vom Laufwerk, wenn sie sein Passwort kennen, sonst über AniBox auf diesem Gerät, solange es läuft.
3. **Meine Geräte + Freunde**: dasselbe, und du kannst sie auch unter **Mit Freunden teilen** anbieten.
- Deine Bibliotheken von vor 0.68 starten bei **Meine Geräte**, damit nichts verschwindet. Eine Bibliothek, die du später hinzufügst, startet bei **Nur dieses Gerät**.
- Die Seite einer Serie sagt, woher sie spielt: **Spielt vom Laufwerk von SHIELD**, **Spielt von PATSCHGO-PC (AniBox muss dort offen sein)** oder warum sie hier nicht spielt.
- **Einstellungen → Geräte und Verbindung → Teilen** fasst zusammen, was dieses Gerät herausgibt. Einzelne Ordner außerhalb einer Bibliothek bleiben dort unter **Erweitert**.
- Das Laufwerkspasswort des Shield öffnet seine Laufwerke für jedes Gerät, das es kennt, egal was du hier wählst. Behalte es nur auf Geräten, denen du vertraust.
- Serien in **Nur dieses Gerät** sind auf deinen anderen Geräten versteckt, ihre Namen stehen aber noch in der Bibliotheksliste des Sync-Ordners. Eine ältere App sagt bei so einer Liste „App aktualisieren“: aktualisiere diese App zusammen mit dem PC oder vorher.
see: link, friends

## sync | Wie dieses Gerät und der PC gleich bleiben
group: start
screens: home, settings
words: abgleich abgleichen sync pc fortschritt gesehen neueste bibliothek offline
> Der PC schreibt die Bibliothek in den Sync-Ordner; dieses Gerät schreibt daneben, was du schaust.
1. **Jetzt abgleichen** auf Start oder unter **Einstellungen → Bibliothek → Sync-Ordner** liest die neueste Bibliothek. -> settings
2. Was du hier schaust, kommt in den Sync-Ordner; der PC liest es, wenn er das nächste Mal läuft.
- Auf jedem Gerät gewinnt die neueste Stelle. Der Abgleich markiert nie eine Folge als nicht gesehen; das machst nur du, von Hand.
- „Nicht abgeglichen“: Die Bibliothek vom letzten Abgleich bleibt sichtbar, und was du schaust, wird gemerkt und später geschickt.
- „App aktualisieren“: AniBox am PC ist neuer als diese App. Siehe Updates.
- Zuordnungen, Sperren und Bestätigungen von hier gehen auch an den PC.
- Eine Folge, die du von Hand auf ungesehen gesetzt hast, bleibt ungesehen: eine ältere Gesehen-Zeile von einem anderen Gerät oder einer Kopie markiert sie nicht wieder; nur wenn du sie wieder zu Ende schaust.
- Eine leere Bibliotheksliste auf der Freigabe ersetzt nie eine mit Serien; eine viel kleinere wartet erst einen Tag.
see: start, review, updates

## homebase | Die Shield führt die Bibliothek
group: shield
screens: settings
only: tv
words: shield bibliothek führen lesen festplatten ohne pc bibliotheken erkennen
> Die Shield kann ihre eigenen Festplatten lesen, die Serien erkennen und die Bibliothek für deine Handys selbst schreiben.
1. **Einstellungen → Bibliothek → Bibliothek auf diesem Gerät** → **Dieses Gerät führt die Bibliothek** einschalten. -> settings
2. **Bibliotheken …**: die Ordner mit deinen Serien oder Filmen ankreuzen, was jeder enthält, in welcher Sprache die Titel sein sollen und wie aus Ordnern Serien werden: **Eine pro Ordner** (Unterordner gehören zur Serie) oder **Jeder Videoordner** (jeder Ordner mit Videos ist eine eigene Serie).
3. **Speichern**, dann **Jetzt lesen**. Danach liest sie die Festplatten etwa einmal am Tag, solange AniBox offen ist. Ein Ordner tiefer auf einer Festplatte: **Aus einem Ordner wählen…** → den Ordner mit den Bibliotheken öffnen → jede ankreuzen → **Hinzufügen** (oder **Diesen Ordner hinzufügen** für den offenen).
4. Ein Handy hinzufügen: **Einstellungen → Geräte und Verknüpfung → Handy oder PC verbinden** zeigt den Code zum Scannen.
- AniBox braucht **Zugriff auf alle Dateien**, um die Videos auf den Festplatten zu sehen. Ohne ihn stoppt das Lesen und zeigt **Zugriff auf alle Dateien erlauben**.
- Beim ersten Mal lädt sie die Anime-Listen (etwa 60 MB, dann einmal pro Woche).
- Online werden nur Seriennamen nachgeschlagen (AniList, Kitsu, Wikidata). Deine Videodateien werden nur gelesen.
- Wenn der PC läuft, schreibt er die Bibliothek weiterhin; Serien, die die Shield gefunden hat, bleiben.
see: review, infofiles, start

## library | Zurechtfinden in der Bibliothek
group: start
screens: library
words: mediathek suchen filter sortieren sprache dub sub gesehen anime serien filme ova dokumentation heimvideo
> Die Chips oben wechseln zwischen Anime, Serien, Filmen, Dokumentationen und Heimvideos; **Filter** grenzt ein.
1. **Bibliothek** öffnen. -> library
2. [tv] **Suchen** im Menü links öffnet das Suchfeld.
2. [phone] Auf die Lupe tippen, um nach englischem oder japanischem Titel zu suchen.
3. **Filter**: Bibliothek, Art (OVAs, Specials, ONAs …), gesehen, Sprache (deutscher Dub, englische Untertitel …) und Reihenfolge.
- **Zurücksetzen** im Filter stellt alles zurück.
- **Heimvideos** sind nach Datum sortiert, das neueste zuerst, und werden nie online nachgeschlagen. Die Art einer Bibliothek wählst du am PC (Einstellungen → Bibliothek) oder, ohne PC, wenn du deine Bibliotheken auswählst.
see: show

## surprise | AniBox eine Serie aussuchen lassen (Überrasch mich)
group: start
screens: home, library
words: überraschung zufall zufällig würfel würfeln neu auswählen entscheiden was schauen mischen surprise random
> Der Würfel oben auf der Startseite und in der Bibliothek sucht eine zufällige Serie aus den Bibliotheken aus, die du wählst.
1. [tv] Geh auf der **Startseite** oder in der **Bibliothek** ganz nach oben und wähl den Würfel.
1. [phone] Tipp oben auf der **Startseite** oder in der **Bibliothek** auf den Würfel.
2. Wähl eine oder mehrere Bibliotheken, oder **Alle Bibliotheken**. Schalte **Auch Serien, die ich schon gesehen habe** ein, wenn auch die drankommen dürfen.
3. **Serie auswählen**. Dann **abspielen**, **Infos zur Serie** oder **Neu würfeln**.
- Ohne den Schalter bleiben Serien draußen, bei denen jede Folge gesehen ist; angefangene kommen weiter dran, und Abspielen macht dort weiter, wo du aufgehört hast.
- Neu würfeln zeigt keine Serie zweimal, bis alle anderen dran waren. Ein Kinderprofil bekommt nur seine eigenen Serien.
see: library, show

## show | Die Seite einer Serie
group: start
screens: show
words: serie seite folgen fortsetzen abspielen von vorn gesehen markieren mehr fehlt tracking mehr wie das ähnlich empfehlungen
> Alles für eine Serie: abspielen, Folgen, deine Listen und was fehlt.
1. **Fortsetzen** macht dort weiter, wo du aufgehört hast; **Von vorn** spielt die erste Folge.
2. Eine Folge wählen, um sie abzuspielen, oder über **Mehr** als gesehen oder nicht gesehen markieren.
3. [phone] **Am TV** spielt sie auf einem Fernseher in deinem WLAN (Chromecast, Smart-TV, CastApp TV, Roku, Apple TV). **Aufs Handy laden** behält sie für unterwegs.
- Die TV-Zeile sagt, ob der Fernseher sie so abspielt, oder warum nicht.
- **Nicht auf deinen Laufwerken** zeigt andere Staffeln, OVAs und Filme der Serie.
- **Mehr wie das** am Ende zeigt ähnliche Serien, deine zuerst. Umschalten zwischen **Alle**, **Auf meinem Server**, **Neu für mich** und **Server + meine Dienste** (die Dienste, die du bei Wo streamen angehakt hast).
- **Zuordnung und Sperre** zeigt die MyAnimeList-Zuordnung und die Sperre. Siehe Zuordnungen auf „Prüfen“ kontrollieren.
see: player, castapp, downloads, review

## player | Eine Folge schauen
group: watching
screens: player
words: player abspielen pause überspringen opening ending schlaf timer nächste schaust du noch spuren ton untertitel knöpfe fernbedienung
> Der Player merkt sich die Stelle, überspringt Openings und spielt die nächste Folge von selbst.
1. [tv] OK pausiert, Links und Rechts springen zurück und vor (10 Sekunden, außer du änderst die **Sprungweite**), Hoch oder Runter zeigt die Knöpfe, Zurück schließt. Links oder Rechts **gedrückt halten** spult zurück oder vor.
1. [phone] Aufs Bild tippen, um die Knöpfe zu zeigen. Die linke oder rechte Bildhälfte **gedrückt halten** spult zurück oder vor.
2. **Ton** und **Untertitel** wählen die Spur für diese Folge. Keine Untertitel in deiner Sprache? **Untertitel aus Sprache** schreibt sie auf diesem Gerät, offline.
3. **Opening überspringen** / **Ending überspringen** erscheint, während sie laufen.
4. **Schlaf-Timer**: nach ein paar Minuten oder am Ende dieser Folge.
- Nach drei Folgen am Stück fragt AniBox **Schaust du noch?**.
- [phone] Verlässt du die App beim Abspielen, läuft das Video in einem kleinen Fenster weiter.
- [phone] Über mobile Daten fragt AniBox erst: **Über mobile Daten abspielen**.
- **Auf dem TV abspielen** oben schickt die Folge ab der Stelle an einen Fernseher.
- **Einstellungen → Anschauen → Player**: **Sprungweite** (5 bis 60 Sekunden) und **Gleichmäßige Lautstärke** (leise Stimmen lauter, laute Szenen leiser).
- **Einstellungen → Anschauen → Zählt als gesehen bei** zeigt die Einstellung des PCs („80 % · eingestellt auf <PC>“); ohne PC zählt eine Folge bei 95 %.
see: langs, skip, subsonline, castapp

## langs | Ton- und Untertitelsprachen
group: watching
screens: settings, player
words: ton audio untertitel sprache dub sub japanisch deutsch englisch spur automatisch immer aus
> Wähle deine Sprachen einmal; AniBox nimmt bei jeder Folge den passenden Ton und die passenden Untertitel.
1. **Einstellungen → Anschauen → Sprachen und Untertitel → Tonsprachen** und **Untertitelsprachen**: die beste zuerst. -> settings
2. **Untertitel**: **Automatisch** zeigt Untertitel in deinen Sprachen, außer der Ton ist schon diese Sprache; sonst **Immer** oder **Aus**.
- Keine gewählt = wie AniBox am PC.
see: player, subsonline

## skip | Openings und Endings überspringen
group: watching
screens: settings, player
words: überspringen opening ending intro outro abspann vorspann op ed vorschau rückblick synchro tv-aufnahme ton
> Während Openings und Endings erscheint ein Knopf zum Überspringen, oder AniBox überspringt sie von selbst.
1. **Einstellungen → Anschauen → Überspringen**: **Openings von selbst überspringen** und **Endings von selbst überspringen**. -> settings
2. **Openings und Endings am Ton erkennen** (an, wenn neu): Startet eine Folge ohne Sprungmarken, vergleicht dieses Gerät ihren Ton mit den Folgen daneben im selben Ordner und findet das Opening und Ending, das sie gemeinsam haben. Der Knopf erscheint, sobald das fertig ist, meist ab der zweiten Folge. Klappt auch bei Synchros und TV-Aufnahmen.
3. **Auf dem TV abspielen**: Die Leiste **Läuft auf dem TV** zeigt denselben Knopf zum Überspringen, und CastApp ab 4.12 zeigt ihn auch auf seiner Wiedergabekarte.
- Zuerst nutzt es die Openings und Endings, die der PC gefunden hat (Kapitel, oder **Find opening and ending** am PC), dann das, was dieses Gerät gefunden hat.
- Nur zu Hause oder vom eigenen Laufwerk dieses Geräts, nie über mobile Daten. Nichts geht ins Internet. **Neu suchen** fängt von vorn an.
- **Vorschau überspringen** erscheint nach einem Ending, wenn danach die Vorschau auf die nächste Folge kommt.
see: player, castapp

## subsonline | Untertitel online
group: watching
screens: player, settings
words: untertitel online suchen jimaku opensubtitles schlüssel laden fehlen
> Hat eine Folge keine Untertitel in deiner Sprache, kann der Player online danach suchen.
1. **Einstellungen → Konten und Plex → Untertitel-Seiten → Auf dem Handy einrichten**: Code scannen und die Schlüssel auf dem Handy eintippen. -> settings
2. Beim Abspielen: **Untertitel** → **Untertitel online suchen …** und einen wählen.
- Jimaku hat japanische Untertitel für Anime, OpenSubtitles viele Sprachen. Beide sind kostenlos und freiwillig.
- Deine Schlüssel bleiben versiegelt auf diesem Gerät; sie gehen weder an den PC noch in den Sync-Ordner.
see: langs

## profiles | Wer schaut, und PINs
group: watching
screens: settings
words: profil profile wer familie kinder pin benutzer
> Jedes Profil hat seinen eigenen Fortschritt; die Profile kommen von AniBox am PC.
1. **Einstellungen → Anschauen → Profile**: das Profil wählen. -> settings
2. **Beim Start fragen, wer schaut** fragt jedes Mal, wenn AniBox aufgeht.
- Ein Profil mit PIN fragt danach. Ein Kinderprofil sieht nur seine eigenen Serien.
- Ein Kinderprofil hat keine **Einstellungen** und kein **Prüfen**, und auf der Seite einer Serie keinen Tracking-Kasten, keine Titelsprache und kein Zur Sammlung hinzufügen. **Dein Profil → Profil wechseln** öffnet Wer schaut; die PIN eines Erwachsenen wird wie immer gefragt.
- Serien, die die Shield nach dem letzten Export des PCs gefunden hat, folgen auch den Bibliotheken des Kinderprofils. Eine PIN wird auf diesem Gerät selbst geprüft: 6 oder mehr Ziffern sind sicherer.
- Zum Verlassen eines Kinderprofils wird jedes Mal die PIN irgendeines Erwachsenen gefragt; nach 5 falschen PINs heißt es eine Minute warten. AniBox kehrt zum Kinderprofil zurück, wenn es startet, wenn der Bildschirm ausgeht und nach 30 Minuten ohne Benutzung.
- **Einstellungen → Anschauen → Dieses Gerät startet als**: Mit einem Kinderprofil hier zeigt AniBox beim Start nur dieses Profil. Halte OK (oder drücke lange) darauf, um die Erwachsenen zu sehen.
- Schlafenszeit und Tageslimit kommen vom PC und zählen auf jedem Gerät; die PIN eines Erwachsenen gibt 30 Minuten mehr. **Dein Profil → PIN** ändert deine eigene PIN auf jedem verknüpften Gerät.
- Sucht ein Kind eine Serie, die es noch nicht schauen darf, steht sie unter **Einen Erwachsenen fragen**: Die PIN eines Erwachsenen erlaubt sie einmal oder immer, oder **Frage schicken** an das Handy oder den PC eines Erwachsenen.
see: sync

## channels | Deine Sender
group: channels
screens: home, channels
words: sender kanal kanäle tv live einschalten programm hoch runter verpasst wiederholung neu sendepause werbung pause retro zurück zu live
> Sender machst du in AniBox am PC; hier schaltest du ein, und die Folge läuft schon.
1. Auf **Start** unter **Deine Sender** einen Sender wählen. -> home
2. [tv] Kanal hoch und runter auf der Fernbedienung wechseln den Sender.
2. [phone] Nächste und vorherige wechseln den Sender.
3. **Verpasst?** spielt, was gerade zu Ende ging, von vorn.
- Werbepausen, das Logo und der Retro-Look vom PC laufen hier auch.
- Pause hält den Sender nicht an: Du schaust danach etwas hinterher. **Zurück zu live** springt dorthin, wo er gerade ist.
- **Neu** und **Wiederholung** sagen, ob eine Folge zum ersten Mal läuft.
see: plexlive

## plexlive | Deine Sender in Plex Live TV
group: channels
screens: settings, channels
only: tv
words: plex live tv dvr tuner hdhomerun xmltv programm verbinden 8484 sender nicht gefunden schwarzes bild
> Die Shield wird zu einem TV-Tuner für Plex, so erscheinen deine Sender in Plex Live TV, auch unterwegs.
1. **Einstellungen → Fernseher → Deine Sender in Plex** → **Meine Sender in Plex zeigen** einschalten. -> settings
2. In Plex Web am PC: **Settings → Live TV & DVR → Set up Plex DVR**.
3. **Don't see your device?** → die Adresse von der Karte eintippen (zum Beispiel 192.168.1.20:8484) und Connect.
4. Als Programmführer **XMLTV guide** wählen und die Guide-Adresse von der Karte eintippen (sie endet auf /xmltv.xml).
5. Die Sender angekreuzt lassen, dann in Plex **Live TV** öffnen.
- Solange es läuft, zeigt sich eine Benachrichtigung: Lass sie, AniBox muss für Plex weiterlaufen.
- Ton, den Plex nicht nimmt, wird auf der Shield in AAC umgewandelt; deine Dateien bleiben, wie sie sind.
- Untertitel kommen nicht in Plex Live TV an, und Videos in 10-Bit-H.264 (Hi10P), AV1, VP9, MPEG-2 oder XviD zeigen dort ein schwarzes Bild.
- Zwei Plex-Zuschauer gleichzeitig; ein dritter bekommt „kein Tuner frei“.
see: plextrouble, channels, burnin

## plextrouble | Plex Live TV klappt nicht
group: fix
screens: settings
only: tv
words: plex live tv tuner nicht gefunden klappt nicht schwarz kein bild kein ton programm leer 503 belegt test
> Teste zuerst den Tuner auf der Shield: Das prüft alles ohne Plex.
1. **Einstellungen → Fernseher → Deine Sender in Plex → Tuner testen** (etwa 10 Sekunden). -> settings
2. „Der Tuner antwortet nicht“: **Meine Sender in Plex zeigen** aus- und wieder einschalten.
3. „Noch keine Sender“: in AniBox am PC einen Sender machen, dann in seinen Einstellungen (**Settings → Devices and link**) **Write now**.
4. „Beide Tuner sind belegt“: Plex schaut oder nimmt auf; später nochmal testen.
5. Immer noch nicht: **Was zuletzt passiert ist** auf der Karte zeigt, was Plex wollte. Dann **Einstellungen → Werkzeuge und Reparaturen → Klappt etwas nicht? → Fehlerinfo senden**.
- Plex findet die Shield nicht: ihre Adresse mit :8484 selbst eintippen; Plex' Suche übersieht Tuner oft.
- Der Programmführer bleibt leer: Endet die Guide-Adresse auf /xmltv.xml? Dann in Plex den Guide neu laden.
see: plexlive, checksetup

## burnin | Untertitel in Plex Live TV (Test)
group: channels
screens: settings
only: tv
words: untertitel einbrennen eingebrannt plex live tv test tempo bild
> Plex Live TV lässt getrennte Untertitel weg. Dieser Test prüft, ob die Shield sie schnell genug ins Bild zeichnen kann.
1. **Einstellungen → Fernseher → Untertitel im Bild (Test) → Test starten**. -> settings
2. Eine Serie wählen (gestylte Untertitel stehen oben). Der Test nimmt ihre erste Folge.
3. Ergebnis lesen: „Es kommt mit“, „Gerade so“ oder „Es kommt nicht mit“. **Probe ansehen** zeigt eine Minute davon.
- Für ein echtes Ergebnis läuft während des Tests auf einem anderen Gerät etwas in Plex.
see: plexlive

## castapp | Auf dem TV abspielen
group: watching
screens: show
words: tv fernseher cast castapp am tv shield chromecast dlna samsung lg roku apple tv airplay warteschlange
> AniBox schickt die Folgen selbst an einen Fernseher in deinem WLAN: Chromecast, Smart-TVs (DLNA), CastApp TV, Roku und Apple TV. CastApp braucht es dafür nicht.
1. Eine Serie öffnen, **Am TV** tippen und in der Liste den Fernseher wählen.
2. **Läuft auf dem TV** steht über den Tabs unten und in der Benachrichtigung: zurück, Pause/Abspielen, vor; tippe auf die Leiste für die Zeitleiste, Zurück, Weiter und **Stopp**.
3. Im Player schickt der Knopf **Auf dem TV abspielen** oben die Folge ab der Stelle weiter, wo sie ist.
- Dateien, die ein Fernseher nicht kann, wandelt dieses Gerät unterwegs um (TV-Aufnahmen bekommen frischen Ton). Lehnt ein Smart-TV eine Datei ab, bekommt er sie beim zweiten Versuch umgewandelt.
- Untertitel: Chromecasts, Smart-TVs und CastApp TV bekommen sie als Text, Roku und Apple TV ins Bild gebrannt.
- Ein Apple TV zeigt beim ersten Mal vielleicht einen 4-stelligen Code: gib ihn einmal in AniBox ein.
- Roku kann nicht springen: ein Sprung startet den umgewandelten Stream ab dort neu.
- Ist CastApp auf diesem Gerät, gibt es in der Liste zusätzlich **Über CastApp**.
- Was du auf dem Fernseher schaust, zählt hier wie jede Folge.
see: show, convert

## downloads | Downloads für unterwegs
group: away
screens: show
only: phone
words: download offline flugzeug mobile daten speicher löschen
> Behalte Folgen auf dem Handy, um sie ohne dein Heimnetz zu schauen.
1. Eine Serie öffnen und bei einer Folge **Aufs Handy laden** wählen (am besten im WLAN zu Hause).
2. Geladene Folgen zeigen **Auf diesem Handy** und spielen zuerst von dort.
3. **Download löschen** macht den Platz wieder frei.
see: away

## away | Unterwegs schauen
group: away
screens: settings, setup
words: unterwegs tailscale vpn mobile daten draußen reise fern adresse zuhause 100. link anibox link überall router port
> Deine Videos bleiben auf den Festplatten zu Hause. Unterwegs erreicht das Handy sie über **AniBox Link**, eingebaut: nichts zu installieren, kein Konto.
1. Verbinde dieses Handy einmal mit der Shield (ihr QR-Code oder der 6-stellige Code). Danach finden sie sich in jedem Netz, verschlüsselt, und sonst bekommt niemand eine Antwort. **Einstellungen → Geräte und Verknüpfung → Verknüpfte Geräte** zeigt, wie jedes Gerät erreicht wird. -> settings
2. Lass auf der Shield **Den Router um einen Port bitten** an. Bei einer FRITZ!Box einmal „Selbstständige Portfreigaben für dieses Gerät erlauben“ für die Shield anhaken; dann erreicht dein Handy sie auch in strengen Mobilfunknetzen.
- Wenn sich zwei Geräte nicht direkt erreichen, reicht ein drittes die Daten weiter (die Shield macht das von sich aus).
- Handy verloren? **Entfernen** in Einstellungen → Geräte und Verknüpfung → Verknüpfte Geräte: deine anderen Geräte bekommen einen neuen Schlüssel.
- Über mobile Daten braucht eine Folge etwa 0,3 bis 1,7 GB; Downloads zu Hause sparen Daten.
- Bei Plex angemeldet? Ist die Shield nicht erreichbar, läuft eine Serie, die Plex auch hat, über Plex als kleinerer Stream (720p; **Einstellungen → Anschauen → Unterwegs: über Plex**).
### Tailscale, ein zweiter Weg
1. Tailscale auf der Shield und auf diesem Handy installieren, mit demselben Konto.
2. Auf der Shield in Tailscale **Subnet routing** für dein Heimnetz einschalten.
3. Tailscale hier einschalten, bevor du losgehst.
4. Wahlweise: **Einstellungen → Geräte und Verknüpfung → Erweitert → Adressen deiner Geräte** merkt sich eine **Adresse im Heimnetz** und eine **Tailscale-Adresse** der Shield. -> settings
- Die App probiert beide gleichzeitig und nimmt, was antwortet: zu Hause die Heimadresse, unterwegs die Tailscale-Adresse.
- Die Einstellungen zeigen, wie es verbunden ist: „über dein Heimnetz“ oder „über Tailscale“.
- Für den Gerätetest ist Tailscale der Weg von unterwegs: dt7 („WLAN aus, Tailscale an lassen“) und dt8 (die Shield neu gestartet) kommen nach den Tailscale-Schritten ts1–ts4, und der Bericht nennt für jeden den **genutzten Weg**.
see: downloads, addresses

## addresses | Die Shield wird nicht gefunden
group: fix
screens: settings, setup
words: adresse ip nicht gefunden name gerät freigabe anmelden passwort falsch gastnetz
> Handys finden den Windows-Namen der Shield oft nicht. Tippe ihre Adresse einmal ein.
1. **Einstellungen → Geräte und Verknüpfung → Erweitert → Adressen deiner Geräte** → die Shield → ihre **Adresse im Heimnetz** eintippen, zum Beispiel 192.168.0.20. -> settings
2. Die Geräteliste deines Routers zeigt die Adresse.
3. Wieder nach Benutzername und Passwort gefragt? **Neu anmelden** hinter den Punkten bei **Sync-Ordner**.
- [phone] Zu Hause dein WLAN nutzen (kein Gastnetz). Unterwegs: siehe Unterwegs schauen.
see: away, checksetup

## review | Zuordnungen auf „Prüfen“ kontrollieren
group: lists
screens: review, show
words: prüfen zuordnung bestätigen später falsch ändern myanimelist sperre halb gesperrt offen zuerst fragen
> Stelle sicher, dass jeder Ordner zum richtigen MyAnimeList-Eintrag gehört. Was du hier entscheidest, geht an den PC.
1. **Prüfen** öffnen. -> review
2. Einen Stapel wählen: **Zu prüfen**, **Später** oder **Bestätigt**.
3. **Bestätigen**, wenn der Eintrag zum Ordner passt, **Später** für nachher, oder **Zuordnung ändern** für einen anderen.
- Auf der Serienseite setzt **Zuordnung und Sperre** die Sperre: **Offen** (darf ändern), **Halb gesperrt** (ergänzt nur, was fehlt) oder **Gesperrt** (ändert nichts).
- **Zuerst fragen**: Jede Änderung an der Serie braucht ein eigenes Ja.
- Das ändert nur AniBox' eigene Listen, nie deine Dateien.
see: show, infofiles

## lists | MyAnimeList, AniList und Plex
group: lists
screens: settings, show
words: myanimelist anilist mal plex anmelden tracking zählen gesehen markierungen liste
> Melde dich auf diesem Gerät an, und Folgen, die du hier zu Ende schaust, zählen auf deinen Listen hoch.
1. **Einstellungen → Konten und Plex → Mit dem Handy anmelden**: Code scannen und auf dem Handy anmelden. -> settings
2. Für jede Liste **Gesehene Folgen auf … zählen** einschalten.
3. Plex: **Mit Code anmelden** und den Code auf plex.tv/link eintippen.
4. **Gesehen-Markierungen jetzt abgleichen** markiert in AniBox und Plex als gesehen.
- Der Fortschritt zählt nur hoch und nur bei Serien mit sicherer Zuordnung. Von deinen Listen wird nichts entfernt.
- Auf der Serienseite zeigt und ändert **Tracking** den Eintrag.
- Eine unsichere Zuordnung zeigt unter Tracking „Wartet auf einen sicheren Treffer – bestätige ihn unter Prüfen“ und geht raus, sobald du sie bestätigst. -> review
see: review

## infofiles | Infodateien für Plex von der Shield
group: shield
screens: settings
only: tv
words: infodateien nfo plex nfo series agent schreiben test serie rückgängig
> Die Shield kann die Infodateien, die Plex' Agent „Plex NFO Series“ liest, neben deine Folgen legen.
1. **Einstellungen → Serien-Infos → Infodateien (NFO) → Testserie aussuchen**. -> settings
2. Die Vorschau ansehen, dann schreiben. Die Serie in deiner Plex-Bibliothek mit Infodateien aktualisieren und ansehen.
3. **Sieht richtig aus**: Jetzt können ganze Bibliotheken Infodateien bekommen. **Test rückgängig machen** nimmt sie zurück.
- Nur bestätigte Serien bekommen Dateien; gesperrte nichts. Dateien vom PC werden nie ersetzt.
see: review, homebase

## extras | Neue Folgen, was fehlt und Statistik
group: lists
screens: home, show
words: neue folgen erschienen fehlt statistik sammlungen serie am stück
> Start zeigt neu erschienene Folgen, deine Sammlungen und was du geschaut hast.
- **Neue Folgen erschienen**: Sendetermine von AniList für Serien, die du schaust.
- Angeheftete Sammlungen vom PC erscheinen als Reihen auf Start.
- **Was du geschaut hast**: Folgen, Stunden und deine Serie am Stück, unten auf Start.
- **Nicht auf deinen Laufwerken** auf einer Serienseite zeigt andere Staffeln, OVAs und Filme.
see: show

## where | Wo du es streamen kannst
group: lists
screens: show, library, home, settings
words: wo streamen streaming netflix crunchyroll disney prime dienst land tmdb justwatch plan to watch
> Die Seite einer Serie zeigt, welche Streamingdienste in deinem Land sie haben. Ein Knopf öffnet die App des Dienstes.
1. **Einstellungen → Serien-Infos → Wo streamen**: schalte es an, dann **Am Handy einrichten** und füge dort deinen kostenlosen TMDB-Schlüssel ein. -> settings
2. Hake **Deine Dienste** an. **Nur meine Dienste** lässt die anderen weg; **Leihen und Kaufen zeigen** nimmt Bezahlangebote dazu.
3. Die Seite einer Serie zeigt **Wo streamen in** deinem Land, und welche Folgen nicht auf deinen Platten sind. -> library
4. Die Suche in **Bibliothek** zeigt auch Serien, die du nicht hast; öffne eine für **Zu „Plan to watch“ hinzufügen**. -> library
- Es fängt mit dem Land und den Diensten an, die du in AniBox auf dem PC gewählt hast. Der TMDB-Schlüssel bleibt auf diesem Gerät.
- **Jetzt bei deinen Diensten** auf Home: etwas aus deinem Plan to watch oder aus „Was fehlt“ ist bei einem deiner Dienste angekommen.
- Daten von JustWatch, über TMDB.
see: lists, extras

## convert | Ein Video spielt nicht
group: fix
screens: player, show, settings
words: spielt nicht fehler schwarz ruckelt hi10p 10bit codec hardware decodierung dts truehd ton umwandeln
> Meist liegt es am Format des Videos. Probier die Software-Decodierung, oder lass den PC eine TV-Kopie machen.
1. **Einstellungen → Anschauen → Player → Hardware-Decodierung** ausschalten und die Folge nochmal probieren. -> settings
2. [phone] Ton oder Bild, das der Fernseher nicht kann (DTS, TrueHD, 10-Bit-H.264): stattdessen aus AniBox am PC auf den Fernseher spielen. Es wandelt den Ton beim Abspielen um und kann eine TV-Kopie machen (**Make copies**).
2. [tv] Immer noch kein Bild: AniBox am PC kann eine TV-Kopie der Serie machen (**Make copies** im TV-Teil der Serie).
- Die TV-Zeile einer Serienseite sagt, was der Fernseher nicht kann.
see: checksetup, castapp

## checksetup | Einrichtung prüfen und Fehlerinfo senden
group: fix
screens: settings
words: einrichtung prüfen fehler bericht senden problem log hilfe
> Ein Knopf prüft den Sync-Ordner, die Anmeldungen, die Festplatten, freien Platz und den Tuner.
1. **Einstellungen → Werkzeuge und Reparaturen → Meine Einrichtung prüfen → Jetzt prüfen**. -> settings
2. **Bericht kopieren** oder **Bericht senden**: Namen und Adressen darin werden ersetzt.
3. Immer noch nicht: **Einstellungen → Werkzeuge und Reparaturen → Klappt etwas nicht? → Fehlerinfo senden**.
4. [tv] **Aufs Handy holen** (unter Fehlerinfo senden) zeigt einen QR-Code. Scann ihn mit dem Handy (gleiches WLAN), dann **Copy all** oder **Save as file** und schick ihn.
5. **Einstellungen → Werkzeuge und Reparaturen → Gerätetests**: Festplatten, Bibliothek, Abspielen, Netzwerk, Online-Dienste, Speicher. **Ganzer Test** führt dich durch jeden Schritt der Checkliste und macht einen Bericht.
- Kein Konto, keine Statistik, keine Absturzberichte: Es wird nichts geschickt, außer du schickst es.
- **Gerätetest (10 Schritte)** (in der Karte Ganzer Test): nur dt1–dt10, in einer Reihenfolge über PC, Shield und Handy, jeder mit seinem Gerät. Ein Schritt eines anderen Geräts sagt, auf welchem Gerät er dran ist, und lässt sich trotzdem hier beantworten, so steht alles in einem Bericht. Beim Öffnen pausiert dieses Gerät seine automatischen Updates, bis dt10 beantwortet ist.
see: addresses, plextrouble

## updates | Updates
group: fix
screens: settings
words: update version neu installieren neuer über apk
> AniBox sucht auf GitHub nach einer neuen Version und installiert sie über Android.
1. **Einstellungen → AniBox → Updates → Nach Update suchen**. -> settings
2. **Update installieren**. Android fragt einmal, ob AniBox Apps installieren darf.
3. **Einstellungen → Werkzeuge und Reparaturen → Alte Update-Dateien** zeigt, wie viel Platz alte AniBox- und CastApp-APKs belegen (auch solche, die Downloader in Download gelegt hat), und entfernt sie mit **Alte Updates aufräumen**. -> settings
- Das Update wird nur installiert, wenn Prüfsumme und Schlüssel zur Veröffentlichung passen.
- Nach dem Update löscht AniBox die heruntergeladene Datei beim nächsten Start von selbst.
- **Updates von selbst installieren** (an, außer du schaltest es aus): Alle paar Stunden lädt AniBox im WLAN oder per Kabel eine neue Version und installiert sie, während du es nicht benutzt. Ab Android 12 fragt Android nichts (nur einmal beim ersten Update nach der Umstellung); ältere Android-Versionen wie die der Shield zeigen beim nächsten Öffnen von AniBox einmal **Installieren**. -> settings
- Unter dem Schalter steht, wenn Android AniBox noch nicht erlaubt, Apps zu installieren (zum Beispiel nach einer Neuinstallation): Drück dort einmal **Erlauben**.
- Unter der Version steht, wer AniBox gemacht hat: **Erstellt von patschgo**.
- Während des **Gerätetests (10 Schritte)** installiert sich nichts von selbst: die Karte Updates zeigt „Testversion … — Updates pausiert für den Gerätetest“ mit **Updates fortsetzen**. Das endet, sobald dt10 beantwortet ist. **Nach Update suchen** geht weiter. Jedes Gerät pausiert, wenn sein eigener Gerätetest geöffnet wird.
- Ein automatischer Download stoppt, wenn WLAN oder Kabel weg ist oder das Netz Daten kostet, und kein Update installiert sich, während Plex einen Kanal über den Tuner von AniBox schaut.
see: sync

## reset | Auf Neuinstallation zurücksetzen
group: fix
screens: settings
words: zurücksetzen neuinstallation frisch neu einrichtung löschen speicher testen deinstallieren entfernen
> Vor dem Deinstallieren: Auf Neuinstallation zurücksetzen entfernt, was Android nicht entfernt (einen Sync-Ordner, den du auf ein Laufwerk verschoben hast, die Verknüpfung auf deinen anderen Geräten). Außerdem startet AniBox hier wie frisch installiert. Deine Videos bleiben.
1. **Einstellungen → Werkzeuge und Reparaturen → Auf Neuinstallation zurücksetzen**. Lies, was weggeht und was bleibt. -> settings
2. Mit anderen Geräten verknüpft? **Meinen verknüpften Geräten sagen, dass sie dieses vergessen** ist angehakt: Sie bekommen einen neuen Link-Schlüssel ohne dieses Gerät.
3. Liegt dein Sync-Ordner auf einem Laufwerk oder in einem freigegebenen Ordner (nicht im eigenen Speicher dieses Geräts)? Du kannst dort **Die Einträge dieses Geräts entfernen** anhaken oder, wenn kein anderes Gerät in den letzten 30 Tagen eine Kopie davon benutzt hat, **Den ganzen AniBox-Sync-Ordner entfernen** (nur die eigenen Dateien von AniBox darin). Die Dateien stehen da, bevor du Ja sagst. Die Knöpfe für Plex, MyAnimeList und AniList öffnen die Seiten, auf denen du den Zugriff zurücknimmst, den du AniBox gegeben hast.
4. Hake **Meine Downloads behalten** an, wenn du sie willst, dann **Verstanden**, dann **AniBox zurücksetzen**.
5. AniBox schließt sich und öffnet mit der ersten Einrichtung. Deinstalliere es jetzt, wenn du willst: Nichts davon bleibt zurück.
- Das lässt sich nicht rückgängig machen. Deinstallierst du ohne Zurücksetzen, bleiben die Verknüpfung auf deinen anderen Geräten (entferne dieses Gerät dort) und ein Sync-Ordner, den du auf ein Laufwerk verschoben hast.
- Verwaltet dieses Gerät die Schlüssel deines Links? Gib diese Rolle zuerst an ein anderes Gerät ab, sonst bekommen die anderen nicht Bescheid.
- AniBox ist in keiner Android-Sicherung: Eine neue Installation startet immer sauber, ohne den alten Sync-Ordner und die alten Einstellungen.
see: updates, link

## news:0.90.1 | Kein Hängen mehr auf dem TV
- **Serien auf der Shield öffnen** geht flüssiger. Die Liste der Anime-Titel wurde mehrmals gleichzeitig vorbereitet, das füllte den Speicher, und AniBox konnte einige Sekunden stillstehen.

## news:0.90.0 | Unterwegs spielt es wieder
- **Unterwegs** laufen Videos über AniBox Link, auch ohne Tailscale. Bisher kam die Bibliothek an, aber jedes Video sagte, dass es hier nicht läuft. -> link
- **Von überall verknüpfen** klappt, wenn du den Code am Handy oder Shield eintippst, und **Mit Freunden teilen** auch. -> link
- **Verknüpfen im selben WLAN** klappt auch, wenn ein PC zwei Netzwerkadressen hat.
- Meldungen fragen nicht mehr nach dem Shield, wenn du keins benutzt.

## news:0.89.0 | AniBox Link ist schneller wieder da
- **Unterwegs** erreicht dein Handy die Shield schneller, auch nach Monaten und wenn sich deine Internetadresse zu Hause geändert hat. Die Shield sucht ein fehlendes Gerät jetzt alle 30 Sekunden statt alle 15 Minuten, mit viel weniger Paketen pro Suche. -> link
- **Nach einem Neustart** versucht es die Shield von selbst noch einmal, wenn der Link nicht gleich starten kann. Vorher konnte er aus bleiben, bis jemand AniBox öffnete.
- **Vom WLAN zu mobilen Daten** und zurück werden deine anderen Geräte sofort gesucht.

## news:0.88.0 | Die Kindersicherung ohne Lücken
- **Was du überträgst, bleibt deins**: Geht AniBox zurück zum Kinderprofil, während deine Folge auf dem TV läuft, werden die Stelle und das Gesehen-Häkchen trotzdem bei dir gespeichert. -> profiles
- Eine offen gelassene Folge **schließt sich**, sobald das Kinderprofil dran ist, damit niemand sie weiterschaut. Deine Stelle bleibt gespeichert.
- **Jede falsche PIN** steht im Hinweis für die Erwachsenen, auch bei „Zeit ist um“ und beim Ändern der PIN.
- **Updates von selbst**: Erlaubt Android AniBox noch nicht, Apps zu installieren, sagt das eine Zeile unter dem Schalter, mit einem Knopf **Erlauben**. -> updates
- **Unterwegs schauen** erklärt zuerst AniBox Link und danach Tailscale unter einer eigenen Überschrift. -> away
- Ein Ordner zählt nur noch als **Anime**, wenn mindestens die Hälfte seiner Serien Anime sind.

## news:0.87.0 | Eine ruhigere Shield
- AniBox Link auf der Shield wacht nur auf, wenn es etwas zu senden gibt, und ein verknüpftes Gerät, das seit über einer Stunde aus ist (ein ausgeschalteter PC), wird alle 15 Minuten statt jede Minute gesucht. Wenn du AniBox öffnest, sucht es sofort wieder. -> link

## news:0.86.1 | Ein deutsches Wort pro Begriff
- Auf Deutsch nutzt die App jetzt ein Wort pro Begriff, wie du es ausgesucht hast: **Bibliothek** (statt teils Mediathek), **Auf dem TV abspielen**, **Werkzeuge und Reparaturen** und **Zuerst fragen**. -> settings

## news:0.86.0 | Kinderprofile besser gesichert
- Zum Verlassen eines Kinderprofils wird jedes Mal die PIN irgendeines Erwachsenen gefragt, mit einer Minute Wartezeit nach 5 falschen PINs. AniBox kehrt beim Start, wenn der Bildschirm ausgeht, und nach 30 Minuten ohne Benutzung zum Kinderprofil zurück. -> profiles
- **Dieses Gerät startet als** (Einstellungen → Anschauen): eine Shield oder ein Handy nur für ein Kind. -> profiles
- Schlafenszeit und Tageslimit pro Kind, gezählt auf jedem Gerät, mit **+30 Min.** für die PIN eines Erwachsenen. Falsche PINs hinterlassen einen Hinweis für den nächsten Erwachsenen. -> profiles
- **Einen Erwachsenen fragen** nach einer Serie, direkt mit PIN, oder die Frage schicken. Ein Erwachsener ändert seine eigene PIN unter **Dein Profil → PIN**. -> profiles

## news:0.85.0 | Gerätetest am Stück, sicherere Daten und Kinderprofile
- **Gerätetest (10 Schritte)** (Einstellungen → Werkzeuge und Reparaturen → Ganzer Test): die zehn Schritte des Gerätetests in einer Reihenfolge über PC, Shield und Handy, jeder mit seinem Gerät. Einen Schritt eines anderen Geräts kannst du auch hier beantworten, so steht alles in einem Bericht. -> checksetup
- Solange der Gerätetest läuft, installiert dieses Gerät kein Update von selbst (**Einstellungen → AniBox → Updates** sagt es, mit **Updates fortsetzen**). Es geht weiter, sobald dt10 beantwortet ist. -> updates
- dt7 und dt8 laufen jetzt über Tailscale, mit den Tailscale-Schritten davor; der Bericht nennt den Weg, auf dem jede Folge kam. -> away
- Ein Kinderprofil hat auf Handy und Shield keine Einstellungen und kein Prüfen; **Dein Profil → Profil wechseln** wechselt zu einem Erwachsenen. -> profiles
- **Zählt als gesehen bei** folgt der Einstellung des PCs (95 % ohne PC). -> player
- MyAnimeList und AniList werden nur für sichere Zuordnungen aktualisiert; eine unsichere wartet („Wartet auf einen sicheren Treffer – bestätige ihn unter Prüfen“). -> lists
- Eine Folge, die du von Hand auf ungesehen gesetzt hast, bleibt ungesehen, und eine viel kleinere oder leere Bibliotheksliste von der Freigabe ersetzt keine gute mehr. -> sync
- **Verknüpfung prüfen** sagt, welches Gerät das ältere AniBox hat, wenn zwei nicht miteinander reden können. -> link
- Fehler von Untertitel-Seiten, Listen-Seiten, Plex und dem Tuner erscheinen in deiner Sprache. -> checksetup

## news:0.84.1 | Eine Größe für die untere Leiste
- Die Beschriftungen der unteren Leiste haben eine gemeinsame Größe, die größte, bei der alle in eine Zeile passen: "Einstellungen" wird auf Deutsch und mit größerer Schrift nicht mehr getrennt. -> settings

## news:0.84.0 | Keine mitten im Wort getrennten Wörter mehr
- Die Jahreszeit-Auswahl in Entdecken zeigt zwei Jahreszeiten pro Zeile mit vollem Namen und das ganze Jahr. -> settings
- Ein deutsches Wort, das zu lang für seine Zeile ist, wird an einer Silbe mit Bindestrich getrennt, nie irgendwo. -> settings

## news:0.83.0 | Updates von selbst
- **Updates von selbst installieren** (Einstellungen → AniBox → Updates, standardmäßig an): AniBox schaut alle paar Stunden im WLAN oder per Kabel nach einer neuen Version, lädt sie und installiert sie, während du es nicht benutzt. -> updates
- Ab Android 12 installiert Android sie ohne Nachfrage (das erste Update nach diesem kann noch einmal fragen). Auf der Shield (Android 11) fragt Android immer einmal: Wenn du AniBox das nächste Mal öffnest, drück auf **Installieren**. -> updates
- **Update installieren** installiert jetzt auch ohne die zusätzliche Seite. AniBox schließt sich dafür; eine Benachrichtigung sagt, wenn es fertig ist. -> updates

## news:0.82.0 | Erstellt von patschgo
- **Einstellungen → AniBox → Updates** sagt jetzt, wer AniBox gemacht hat: **Erstellt von patschgo**, in Hellviolett unter der Version. -> updates

## news:0.81.0 | Überspringen bei jeder Serie, auch am TV
- **Openings und Endings am Ton erkennen** (Einstellungen → Anschauen → Überspringen, an, wenn neu): Folgen ohne Sprungmarken, etwa Synchros und TV-Aufnahmen, bekommen **Opening überspringen**, **Ending überspringen** und **Vorschau überspringen**, sobald dieses Gerät sie mit den Folgen daneben verglichen hat. -> skip
- **Auf dem TV abspielen**: Die Leiste **Läuft auf dem TV** zeigt **Opening überspringen** / **Ending überspringen**, während sie laufen, und die Wiedergabeliste schickt die Zeiten an CastApp ab 4.12. -> skip

## news:0.80.1 | Wieder Ton auf dem Chromecast
- **Auf dem TV abspielen** auf einem Chromecast: Videos, die AniBox vorher umpackt (wie .ts-TV-Aufnahmen), starten wieder mit Ton. Der Ton hat jetzt bis zu 15 Sekunden Zeit statt 2,5; vorher startete das Video ohne Ton, wenn die Freigabe langsam war. -> castapp
- Auf dem TV abspielen beenden oder zu einem anderen TV wechseln schließt AniBox nicht mehr.

## news:0.80.0 | Aufgeräumte Einstellungen, alte Updates weg
- Die Einstellungsseiten bestehen aus Zeilen, die auf- und zugehen, wie am PC: Antippen oder OK öffnet eine. Offene bleiben beim nächsten Mal offen. -> settings
- **Bibliothek**: **Jetzt lesen** kommt zuerst, und jede Bibliothek ist eine geschlossene Zeile; öffne sie, um zu ändern, wer sie sieht. -> homebase
- AniBox löscht seine heruntergeladene Update-Datei nach dem Update. **Werkzeuge und Reparaturen → Alte Update-Dateien** entfernt auch AniBox- und CastApp-APKs, die schon installiert sind, auch aus Download. -> updates

## news:0.79.0 | Die Auswahl der Fernbedienung bleibt, wo du bist
- **Links** geht von überall auf einer Seite ins Seitenmenü, auch von Abspielen auf der Startseite (es sprang vorher nach unten zu „Mehr unter Entdecken“). **Rechts** vom Menü geht zurück, wo du warst. -> start
- Knöpfe behalten die Auswahl, nachdem du sie drückst: **Nach Update suchen**, **Update installieren**, **Jetzt lesen** und der Sync-Knopf schicken sie nicht mehr zur Startseite. -> updates
- Zurück von einer Serienseite zeigt die Bibliothek wieder diese Serie statt den Anfang, und beim Hochblättern springt die Auswahl nicht mehr zur ersten Karte. -> library
- Auf der Startseite geht **Zurück** erst ins Menü; ein zweites Zurück schließt AniBox. -> start

## news:0.78.0 | Private Bibliotheken bleiben privat
- **Nur dieses Gerät** gilt jetzt auch gegen das Laufwerkspasswort: Eine Serie, die AniBox auf einem anderen Gerät in einem Ordner gefunden hat, den dieses Gerät (oder ein anderes) für sich behält, wird überall sonst ausgelassen. Einstellungen → Teilen sagt, was das Laufwerkspasswort noch öffnet und wie du das schließt. -> sharing
- **Nur dieser PC** auf deinem PC: Eine dort privat gemachte Bibliothek wird sofort übernommen, statt als „stark geschrumpfte Bibliothek“ zurückgehalten zu werden, und ein PC mit lauter privaten Bibliotheken zählt nicht mehr als leer. -> sync

## news:0.77.0 | Jeder Fernseher ohne CastApp, Untertitel aus Sprache
- **Am TV** spielt jetzt auch auf Smart-TVs (Samsung, LG, Sony … über DLNA), CastApp TV, Roku und Apple TV, alles ohne CastApp. Was ein Fernseher nicht kann, wird unterwegs umgewandelt. -> castapp
- **Untertitel aus Sprache** in der Untertitel-Liste des Players: dieses Gerät hört die Folge an und schreibt Untertitel, offline (das Sprachmodell wird einmal geladen). -> player
- **Mit Freunden teilen**: Eine neue Freigabe endet nach 30 Tagen, wenn du nichts anderes wählst, mit dem Hinweis, nur Videos zu teilen, die dir gehören oder die du teilen darfst. -> friends
- **Berichte mit meinen Geräten teilen** (Werkzeuge und Reparaturen, zuerst aus): Nur dann kommen Debug-Infos und Testberichte, samt den Seriennamen darin, in den Sync-Ordner für deine anderen Geräte. -> settings

## news:0.76.0 | Auf dem TV abspielen läuft stabiler
- Auf dem TV abspielen auf einem Chromecast läuft weiter, wenn das WLAN kurz weg ist oder der Fernseher etwas braucht: AniBox verbindet sich bis zu 2 Minuten lang wieder, hält Handy und WLAN wach, solange es sendet, und überspringt eine Folge, die der Fernseher ablehnt, statt sich zu schließen. -> castapp
- Hältst du bei einer umgewandelten Folge Zurück oder Vor gedrückt, springt sie jetzt einmal dorthin, wo du loslässt, und es wird keine Folge mehr übersprungen, wenn der Fernseher zweimal „zu Ende“ meldet. -> castapp
- Die Leiste Läuft auf dem TV bleibt, auch wenn der Fernseher lange pausiert, und verschwindet, wenn eine Wiedergabe endet, bevor sie angefangen hat. -> castapp
- Gedrückt halten zum Spulen endet sauber, wenn du den Player verlässt, und die Vorschaubilder lassen den Player beim Schließen nicht mehr hängen. -> player

## news:0.75.0 | Sprungweite, gedrückt halten zum Spulen
- **Sprungweite** unter Einstellungen → Anschauen: Zurück und Vor springen 5, 10, 15, 30 oder 60 Sekunden, im Player, in der Leiste Läuft auf dem TV und in der Benachrichtigung. -> player
- [tv] **Halte** Links oder Rechts auf der Fernbedienung (oder ihre Spultasten) gedrückt, um zurück- oder vorzuspulen: erst 2×, bis zu 32×, je länger du hältst. Lässt du los, geht es von dort weiter. -> player
- [phone] **Halte** die linke oder rechte Bildschirmhälfte gedrückt, um genauso zu spulen. -> player
- Auf einem Chromecast springen die Knöpfe Zurück und Vor der Leiste Läuft auf dem TV immer wieder, solange du sie hältst. -> castapp

## news:0.74.0 | Auf dem Fernseher ohne CastApp, Vorschaubilder, gleichmäßige Lautstärke
- **Auf dem TV abspielen** geht jetzt ohne CastApp: AniBox findet Chromecasts (und Fernseher mit eingebautem Chromecast) in deinem WLAN und spielt dort selbst ab, vom Handy und vom Shield. Ton, den ein Chromecast nicht abspielen kann (Dolby, TV-Aufnahmen), wird neu gemacht, gestaltete Untertitel werden ins Bild gebrannt, dein Untertitel-Aussehen und das Untertitel-Timing der Serie kommen mit, und der Fernseher zeigt das Poster. Mit CastApp kannst du weiterhin **Über CastApp** wählen. -> castapp
- Die Leiste Läuft auf dem TV und die Benachrichtigung steuern auch diese Wiedergaben. -> castapp
- [phone] Ziehst du die Leiste im Player, zeigt ein **kleines Bild** diese Stelle. Einstellungen → Anschauen → Vorschau beim Spulen. -> player
- **Gleichmäßige Lautstärke** unter Einstellungen → Anschauen: Leise Gespräche und laute Action liegen näher beieinander. -> player
- [tv] **Dolby und DTS an TV oder Verstärker** unter Einstellungen → Anschauen: Der Shield gibt den Ton unverändert weiter, deine Anlage dekodiert ihn. -> player

## news:0.73.0 | Den TV vom Handy steuern, aus dem Player streamen, Dateiformate
- [phone] **Läuft auf dem TV**: Solange CastApp aus AniBox spielt, zeigt eine Leiste über den Tabs unten die Folge und den TV, mit 10 s zurück, Pause/Abspielen und 10 s vor. Tippe darauf für die Zeitleiste, Zurück, Weiter, Stopp und CastApp öffnen. Die Benachrichtigung hat dieselben Knöpfe, und ihr Stopp hält jetzt auch den TV an. Braucht CastApp 4.10. -> castapp
- [phone] Der Player hat oben einen Knopf **Auf dem TV abspielen**: Die Folge läuft auf dem TV dort weiter, wo sie war, und der Player auf dem Handy schließt sich. -> castapp
- [phone] Wenn der TV weg ist (ausgesteckt oder ausgeschaltet), endet „Läuft auf dem TV“, statt 20 Minuten zu warten. -> castapp
- Der **Info**-Knopf (i) im Player zeigt jetzt auch den Ton (Codec, Kanäle, kHz) und die Datei (Typ, Größe); eine Tonspur ohne Namen nennt ihr Format („Spur 1 · AAC 2.0“). Die Serienseite nennt den Dateityp. -> player
- **In Downloads speichern** bei jeder Debug-Info und jedem Testbericht (Einstellungen, Einrichtung, Absturz, Gerätetests, Kompletter Test, Erster Test, Check my setup): die Datei landet in Download/AniBox, leicht in einer Dateien-App zu finden und zu senden. -> checksetup

## news:0.72.0 | Korrekturen aus dem Abgleich von Plänen und Geräten
- [tv] Sperren, **Zuerst fragen**, Zuordnungen von Hand und Freigaben für die eigenen Serien des Shield bleiben nach dem nächsten Bibliothek-Lauf (sie konnten zurückfallen, sobald der PC sie gelesen hatte). -> review
- Nach einem Bibliothek-Lauf auf dem Shield oder einem Handy spielen die geteilten Folgen des PCs weiter vom PC (sie hießen „nur auf dem PC“, bis der PC wieder geschrieben hat). -> sync
- Deine Berichte gehen über AniBox Link an den PC, damit sein **Testbericht von allen Geräten** sie hat. -> sync
- [phone] **Auf dem TV abspielen**: Eine übersprungene oder fehlgeschlagene Folge beendet die Liste nicht mehr; eine fehlgeschlagene meldet eine Benachrichtigung. Der Fernseher bekommt die Ton- und Untertitelsprache dieser Serie und eine Warnung, wenn der TV-Check des PCs oder der Dateityp sagt, dass er sie vielleicht nicht abspielt. -> player
- [phone] **Unterwegs: über Plex** (Einstellungen → Anschauen): Bist du bei Plex angemeldet, läuft eine Folge mit mobilen Daten oder wenn ihre Datei nicht erreichbar ist als 720p-Stream von Plex. -> away
- Nur Bibliotheken, die auf ihrem eigenen Gerät auf **Meine Geräte + Freunde** stehen, kann man an Freunde weitergeben. **Verknüpfung prüfen** nennt ein Gerät mit einer anderen AniBox-Link-Version. **Verlassen** gibt diesem Gerät einen neuen Schlüssel für Meine Dateien teilen. -> link

## news:0.71.0 | Prüfen friert nicht mehr ein, ruhigeres Verknüpfung prüfen
- [tv] **Prüfen → Braucht einen Blick** friert mit einer großen Bibliothek nicht mehr ein und schließt AniBox nicht mehr: Die Einträge, die ein Ordner sein könnte, werden jetzt im Hintergrund und viel schneller gesucht. -> review
- **Verknüpfung prüfen**: Der öffentliche Treffpunkt gilt als erreicht, wenn er in den letzten 30 Minuten geantwortet hat (nach einem verpassten Besuch hieß es „nicht erreicht“). Ein Router-Port oder die Akku-Optimierung sind Hinweise mit **!**, kein „Behebe zuerst“. -> link
- Eine Bibliothek mit **Nur dieses Gerät** wird in der Liste der verknüpften Geräte auf den anderen Geräten nicht genannt.
- Eine Bibliothek eines verknüpften Geräts ohne Serien wird nie mehr übernommen (nachdem PC 1.99.0 eine geschickt hatte, war die Bibliothek auf deinem Handy leer). Ist die Bibliothek dieses Geräts leer, holt es sich die des Shields von selbst zurück. -> sync
- [tv] Das runde Neu-laden-Zeichen bleibt nicht mehr über dem Banner der Startseite hängen: Auf dem Fernseher nimm den Abgleich-Knopf oben rechts. -> start

## news:0.70.0 | Übersichtlichere Einstellungen auf dem Fernseher
- [tv] In den **Einstellungen** wird das Menü der App links zu Symbolen, so gibt es nur ein Menü. Drück nach links, um es wieder zu öffnen. -> settings
- Lange Erklärungen unter einem Schalter zeigen ihren ersten Satz; **So funktioniert es** öffnet den Rest. -> settings
- Die Knöpfe der Einrichtung nach einem Absturz rutschen in eine zweite Zeile, statt **Bericht öffnen** zu quetschen.

## news:0.69.0 | Aufgeräumte Serienseiten und Bibliothek
- [phone] **Weiterschauen** ist jetzt eine schmale Zeile. Halte sie (oder eine Karte darunter) gedrückt, um die Folge als gesehen zu markieren, die Serie aus der Reihe zu nehmen oder sie zu öffnen. -> start
- Anime-Seiten haben Knöpfe für **AniList** und **MyAnimeList**, auch Seiten aus Entdecken.
- **Zuordnung und Sperre** ist zu einer Zeile mit der Farbe der Sperre zugeklappt; tippe darauf, um sie zu öffnen. Sie geht von selbst auf, wenn die Zuordnung noch geprüft werden sollte.
- **Gehört dazu**: andere Staffeln, OVAs und Filme derselben Geschichte als Poster, auf jeder Anime-Seite. **Ganze Reihenfolge** öffnet die volle Liste.
- Tippe auf der Seite einer Serie auf ein **Genre**, um alle Serien dieses Genres zu sehen. -> library
- **Entdecken**: Tippe auf den Namen der Staffel, um zu jeder Staffel und jedem Jahr zu springen; die Poster nutzen die ganze Breite.
- **Bibliothek**: **Alle** zeigt jede Art auf einmal (auch Dokus und Heimvideos), eine Zeile wählt das **Gerät**, auf dem die Dateien liegen, und Am Schauen / Nicht angefangen / Gesehen sind ein Tipp. Die Bibliothek merkt sich deine letzte Wahl. -> library

## news:0.68.0 | Geteilt mit, pro Bibliothek
- **Einstellungen → Bibliothek → Geteilt mit**: Jede Bibliothek wählt **Nur dieses Gerät**, **Meine Geräte** oder **Meine Geräte + Freunde**. Das entscheidet, was deine anderen Geräte zeigen und ob dieses Gerät die Dateien herausgibt. Der Schalter „Meine Dateien teilen“ ist weg. -> settings
- Deine bisherigen Bibliotheken starten bei **Meine Geräte**, damit nichts verschwindet. Eine Bibliothek, die du später hinzufügst, startet bei **Nur dieses Gerät**.
- Die Seite einer Serie sagt, woher sie spielt: vom Laufwerk, von einem anderen Gerät (AniBox dort offen), aus deinen Downloads oder warum sie hier nicht spielt.
- **Geräte und Verbindung → Teilen** sagt in Worten, was dieses Gerät herausgibt. -> settings

## news:0.67.1 | Korrekturen aus deinen Shield-Berichten
- [tv] **Einstellungen → TV** konnte den Shield einfrieren, während die App im Hintergrund ihre Ordner ansah. Die Einstellungen sind jetzt fertig, bevor du eine Seite öffnest. -> settings
- Das Protokoll notiert einen Router, der den Port von AniBox Link ablehnt, einmal pro Stunde statt alle 5 Minuten. -> settings
- [tv] **Weiterschauen** auf dem Startbildschirm des Fernsehers funktioniert jetzt (Android lehnte ab, wie AniBox nach seiner eigenen Reihe fragte).
- **Als Datei speichern** auf der Handy-Seite eines Berichts lädt eine echte Datei herunter. Fragt der Browser nach, tippe auf **Behalten**.
- **Einrichtung prüfen**, **Gerätetests** und der **Ganze Test** zeigen einen Balken mit Prozent, Schritt und verbleibender Zeit.
- Ganzer Test: Ein verknüpftes Gerät, das aus ist oder noch nicht neu verknüpft wurde, zählt als **übersprungen (nicht geprüft)**, nicht als Problem. -> settings

## news:0.67.0 | Ganzer Test
- **Einstellungen → Werkzeuge und Reparaturen → Ganzer Test**: ein Schritt für jeden Punkt der Checkliste für zu Hause, den dieses Gerät testen kann, jeweils mit **Bring mich hin**. -> settings
- **Automatische Prüfungen starten** führt Einrichtung prüfen und alle Gerätetests aus und beantwortet die Schritte, die sie abdecken. Antworten, die du selbst gegeben hast, bleiben. -> settings
- **Problem** merkt sich die letzten Zeilen des Protokolls zu deiner Antwort, ohne Namen und Schlüssel. **Senden** oder **Kopieren** gibt einen Bericht mit allem, die Gerätetests eingeschlossen. [tv] Auf einem Fernseher scannst du den QR-Code mit dem Handy. -> settings

## news:0.66.0 | Sicherere Verknüpfung und Teilen
- **AniBox Link** nutzt jetzt bewährte Standard-Verschlüsselung. Aktualisiere alle Geräte und verknüpfe sie einmal neu (auch mit Freunden geteilte Verknüpfungen). -> link
- **Entfernen** eines verlorenen Geräts macht auch einen neuen Schlüssel für Meine Dateien teilen und sagt, was du noch ändern solltest (Passwort der Laufwerke, Plex, Tailscale). -> link
- Eine Bibliothek von einem verknüpften Gerät, die viel kleiner ist als die hier, wird zurückgehalten, bis du **Übernehmen** oder **Meine behalten** wählst. Die letzten 3 Bibliotheken bleiben als Kopien. -> sync
- Serien eines Geräts, das die Verknüpfung verlassen hat, sind ausgegraut. **Ausblenden** oder **Wieder zeigen** unter Einstellungen → AniBox Link. Nichts wird gelöscht. -> link
- **Heimnetze**: Meine Dateien teilen und die Party-Seite antworten nur in einem Heimnetz. Tippe **Das ist Zuhause** oder **Vorerst Zuhause** für eine Stunde, bis heute Abend oder 3 Tage, und entferne alte aus der Liste. -> settings
- Der Plex-Live-TV-Tuner antwortet nur Plex auf diesem Gerät oder der Adresse, die du unter **Plex auf einem anderen Gerät** einträgst. -> plexlive

## news:0.65.0 | Meine Dateien teilen nach Bibliothek
- **Einstellungen → Meine Dateien teilen** listet jetzt die Bibliotheken dieses Geräts, jede mit einem Haken, dazu **Alle teilen** und **Keine teilen**. Angekreuzte laufen auf deinen anderen Geräten; nicht angekreuzte bleiben hier. Eine später hinzugefügte Bibliothek ist erst nicht angekreuzt. -> settings
- Ein Handy ohne Anmeldung für das Laufwerk des Shield spielt eine angekreuzte Bibliothek direkt vom Shield, und wenn das Laufwerk nicht aufgeht, gibt der Shield die Datei stattdessen heraus. -> player
- Einzelne Ordner stehen jetzt unter **Erweitert**, für Videos, die in keiner Bibliothek sind. Ein Ordner in einer Bibliothek geht dort nicht: kreuz stattdessen die Bibliothek an. -> settings

## news:0.64.4 | Deine Bibliothek bleibt beim Verknüpfen
- Die neuere Bibliothek eines verknüpften Geräts (etwa eine leere von einem PC ohne Ordner) nimmt diesem Gerät nicht mehr die Serien weg, die es auf seinen eigenen Laufwerken gefunden hat. Sie bleiben und gehen zurück. -> settings
- Ein Handy mit einer kleinen eigenen Bibliothek behält jetzt auch die Serien der Shield, statt sie beim nächsten Scan wegzulassen. -> settings
- Konnte der Sync-Ordner eines verknüpften Geräts nicht gelesen werden, versucht AniBox es nach einer halben Minute wieder statt nach fünf. -> settings

## news:0.64.3 | Weiterschauen auf dem TV-Startbildschirm
- Der Startbildschirm der Shield hat AniBox' Weiterschauen-Reihe abgelehnt, weil AniBox Android nicht um das Recht dafür gebeten hat. Das tut es jetzt: Nach dem Update erscheinen deine Serien wenige Sekunden nach dem Öffnen von AniBox in der Reihe „Als Nächstes“. AniBox ändert dort weiterhin nur seine eigenen Karten. -> player

## news:0.64.2 | Filmsuche repariert
- 0.64.1 hat auch Dinge wie das Soundtrack-Album eines Films als Film gezählt. Manche Filme (wie der Testfilm "Inception") passten so doppelt und wurden übersprungen. Echte Filme kommen jetzt zuerst. Drück einmal **Jetzt lesen**. -> checksetup

## news:0.64.1 | Mehr Filme gefunden
- Filme, deren Ordnername sich nur durch Satzzeichen unterscheidet („Bionicle Mask of Light“ für „Bionicle: Mask of Light“), werden jetzt gefunden, ebenso Filme mit häufigem Namen wie „Lincoln (2012)“ und ein längerer Titel mit demselben Jahr. Drück einmal **Jetzt lesen**. -> checksetup
- Das Protokoll sagt, wenn Plex nicht gefragt wurde, weil dieses Gerät nicht bei Plex angemeldet ist. -> settings

## news:0.64.0 | Warum ein Film nicht gefunden wurde, und Plex als Ersatz
- Schalte **Namen zeigen** in den Gerätetests ein: Der Bibliothekstest listet dann jede Serie und jeden Film, die nicht erkannt wurden, mit dem Grund (zum Beispiel „Jahr an den Ordnernamen hängen“). -> checksetup
- Filme und Serien, die keine Seite gefunden hat, bekommen Titel, Jahr, Beschreibung und Poster von Plex, wenn AniBox bei Plex angemeldet ist (Einstellungen, Konten und Plex). AniBox liest bei Plex nur. -> settings
- Drück einmal **Jetzt lesen**, um sie zu holen.

## news:0.63.6 | Filmposter eins nach dem anderen
- Wikipedia hat manche Filmposter abgelehnt, wenn AniBox mehrere auf einmal wollte. Jetzt kommen sie nacheinander; drück **Jetzt lesen**, um den Rest zu holen. -> checksetup

## news:0.63.5 | Ein zweiter Weg zu Filmpostern
- Fehlt das Seitenbild bei Wikipedia, nimmt AniBox jetzt das Poster aus dem Infokasten des Films. Drück einmal **Jetzt lesen**, um sie zu holen. -> checksetup
- **Onlinedienste** in den Gerätetests probiert den ganzen Weg zum Filmposter mit einem bekannten Film und sagt, wo er hängt. -> checksetup
- Eine Bibliothek, die so heißt wie einer ihrer Serienordner, behält in den Gerätetests ihren Namen. -> checksetup

## news:0.63.4 | Knöpfe, die aufs Handy passen
- Die Knöpfe bei den Gerätetests, dem Absturzbericht und dem ersten Test rutschen in eine zweite Zeile, wenn sie nicht passen, statt ein Wort Buchstabe für Buchstabe umzubrechen. -> checksetup
- Der Test **Laufwerke** nennt auch die häufigsten Dateiendungen, die er gefunden hat, damit eine fehlende Videoart auffällt. -> checksetup

## news:0.63.3 | Filmposter kommen jetzt wirklich
- Filme, die über **Wikidata** gefunden wurden, bekamen kein Poster, weil Wikipedia Filmposter nur auf Nachfrage liefert. Jetzt wird danach gefragt; drück einmal **Jetzt lesen**, um sie zu holen. -> checksetup

## news:0.63.2 | Handy-Videos und ein faireres Laufwerkstest
- Bibliotheken finden auch **.3gp**-, **.mts**- und **.flv**-Videos (ältere Handy- und Kameravideos). -> checksetup
- Der Gerätetest **Laufwerke** liest Ebene für Ebene, damit ein riesiger Ordner nicht die ganzen 15 Sekunden verbraucht. -> checksetup

## news:0.63.1 | Einstellungen frieren den Shield nicht mehr ein
- Beim Öffnen der **Einstellungen** wurde auf dem Bildschirm-Thread geprüft, wo der Sync-Ordner liegt, was einen Fernseher mit großen Laufwerken einfrieren konnte. Das läuft jetzt im Hintergrund. -> checksetup

## news:0.63.0 | Poster und Infos ohne Schlüssel
- Serien und Filme, die kein Anime sind, bekommen **Poster und Infos** ohne Schlüssel: Ein Bild im Ordner der Serie (poster.jpg, folder.jpg, cover.jpg oder Plex' Bild neben einer Folge) kommt zuerst, dann **TVmaze** für Serien und **Wikidata + Wikipedia** für Filme. Nur genau passende Titel zählen, damit nichts falsch zugeordnet wird. -> checksetup

## news:0.62.1 | Korrekturen aus deinen ersten Gerätetests
- **Verknüpfung prüfen** zeigt Port und Treffpunkt nicht mehr als Fehler, solange noch kein Gerät verknüpft ist. -> link
- Berichte nennen **Kabel** oder **WLAN** richtig, das Gerät, das die Bibliothek geschrieben hat, lassen den App-Namen ganz und sagen "aktualisiert", wenn Android AniBox für ein Update beendet hat. -> checksetup
- **Updates** machen dort weiter, wo sie aufgehört haben, wenn die Verbindung abbricht. -> updates

## news:0.62.0 | Gerätetests zum Senden
- **Einstellungen → Werkzeuge und Reparaturen → Gerätetests**: Laufwerke, Bibliothek, Abspielen, Netzwerk und Verknüpfung, Online-Dienste, Speicher und Tempo. **Alles testen** macht einen Bericht: kopieren oder senden, auf dem Fernseher den QR-Code scannen, und eine Kopie landet im Sync-Ordner. Adressen und Namen werden herausgenommen. -> checksetup

## news:0.61.3 | Die Einstellungen frieren bei einer großen Bibliothek nicht mehr ein
- **Infodateien für Plex** hat beim Zeichnen der Einstellungen für jede Folge die Laufwerke geprüft, deshalb ist der Bildschirm bei einer großen Bibliothek eingefroren. Jetzt wird jedes Laufwerk einmal geprüft, und das im Hintergrund. -> homebase

## news:0.61.2 | Große Bibliotheken lesen, ohne einzufrieren
- **Weniger Speicher beim Lesen**: Die Anime-Titellisten brauchten so viel Speicher, dass die Shield nur noch aufgeräumt hat und der Bildschirm eingefroren ist. Jetzt brauchen sie nur noch einen Bruchteil davon, und AniBox darf mehr vom Speicher des Geräts nutzen. -> homebase
- Ein Lesen, das endete, weil AniBox geschlossen wurde, startet beim nächsten Öffnen nicht von selbst neu: Drück **Jetzt lesen**.
- **Absturzhinweis**: Ist AniBox abgestürzt oder eingefroren, sagt es das beim nächsten Start. **Bericht öffnen** zeigt den Grund, mit **Fehlerinfo senden**, **Fehlerinfo kopieren** und am Fernseher dem QR-Code fürs Handy. -> checksetup

## news:0.61.1 | Das Lesen friert die App nicht mehr ein
- **Kein Einfrieren mehr beim Lesen**: Der Bildschirm hat die beschäftigten Laufwerke während des Lesens ständig abgefragt, deshalb hat Android AniBox geschlossen. Diese Prüfungen laufen jetzt im Hintergrund. -> homebase
- **Meine Einrichtung prüfen** und **Erster Test** am Fernseher: **Aufs Handy holen** zeigt auch für diese Berichte einen QR-Code. -> checksetup
- Ein klareres „Noch keine Bibliothek“: Es sagt jetzt, ob noch Bibliotheken angehakt werden müssen oder nur **Jetzt lesen** fehlt.
- Die Fehlerinfo nennt, warum AniBox zuletzt beendet wurde (eingefroren, abgestürzt, kein Speicher), um die Ursache zu finden.

## news:0.61.0 | Mehrere Bibliotheken auf einmal
- **Aus einem Ordner wählen…** in der Bibliotheksliste: Öffne den Ordner mit deinen Bibliotheken, hak jede an und drück auf **Hinzufügen**. Jeder angehakte Ordner wird eine eigene Bibliothek. -> homebase

## news:0.60.1 | Korrekturen aus deinem Shield-Test
- **Das Lesen findet deine Serien wieder**: Ohne **Zugriff auf alle Dateien** hat Android AniBox die Ordner gezeigt, aber die Videos versteckt, also kam jede Bibliothek leer zurück. Das Lesen prüft das jetzt zuerst und zeigt **Zugriff auf alle Dateien erlauben**. -> homebase
- **Fehlerinfo vom Fernseher**: **Einstellungen → Werkzeuge und Reparaturen → Aufs Handy holen** zeigt einen QR-Code; dein Handy öffnet den Bericht zum Kopieren oder Speichern. -> checksetup
- Die Startseite nennt das Gerät, das die Bibliothek zuletzt geändert hat (nicht immer „den PC“).
- Einrichtung: Zurück von Androids Zugriffsseite geht es mit den Ordnern deiner Festplatten weiter, und **Erstmal überspringen** sagt, was das bedeutet.
- Der Ordner **Android** wird nicht mehr als Bibliothek angeboten, und **Freigegebenen Ordner nutzen (älteres AniBox)** liegt jetzt unter **Geräte und Verknüpfung → Erweitert**.

## news:0.60.0 | Sichereres Verknüpfen und Teilen
- **Einfacheres Verknüpfen**: ein Feld nimmt einen 6-stelligen oder 12-stelligen Code, **Verknüpfung prüfen** testet die Verknüpfung und nennt das eine, was zu beheben ist (auf Handys mit einem Knopf zu den Akku-Einstellungen), und Schlüsselhüter, Max. Geräte, Immer annehmen und Tailscale liegen unter **Erweitertes Verknüpfen**. Die Einrichtung hat einen Knopf direkt zum Verknüpfen. -> link
- **Ein entferntes Gerät bleibt entfernt**, auch wenn es im selben Plex-Konto angemeldet ist. -> link
- **Mit Freunden teilen**: Freigaben können nach 7, 30 oder 90 Tagen enden, zeigen, wann der Freund zuletzt verbunden war, gelten nur für das Gerät, das den Code genommen hat, und ruhen, solange AniBox Link aus ist. Mach einen neuen Freigabe-Code, wenn du einen mit 0.59 gemacht hast. -> friends
- **Weiterschauen überspringt Filler und Rückblicke**, wenn diese Einstellungen an sind. -> library
- **Heimvideos**: Daten wie 12.05.2018 werden gelesen, Kameranummern sind keine Jahre mehr, und du kannst ein Datum von Hand setzen. -> library
- Schneller und stabiler: die App ist kein Debug-Build mehr, eine geteilte Bibliothek bleibt im Speicher, nach einem Absturz offene Router-Ports werden beim nächsten Start geschlossen, und Updates auf TV-Boxen ohne die Seite "Unbekannte Apps" öffnen die Sicherheitseinstellungen. -> updates

## news:0.59.0 | Mit Freunden teilen
- **Dieses Gerät mit einem Freund teilen**: ein Code für ein Gerät eines Freundes, nur die Bibliotheken, die du ankreuzt, und du drückst Annehmen. Er sieht keine deiner anderen Geräte oder Einstellungen, und seine Gesehen-Markierungen bleiben bei ihm. -> friends
- **Mit mir geteilt**: tipp oder scanne den Code eines Freundes, dann öffne und spiele ab, was er teilt. -> friends

## news:0.58.0 | Heimvideos und Dokumentationen
- Zwei neue Bibliotheksarten: **Heimvideo** und **Dokumentation**, mit eigenen Chips in der Bibliothek und eigenen Reihen auf der Startseite. -> library
- **Heimvideos** werden nie online nachgeschlagen und sind nach Datum sortiert, das neueste zuerst. Wähle die Art am PC oder hier, wenn du ohne PC deine Bibliotheken auswählst. -> library

## news:0.57.0 | Prozent beim Einlesen
- **Das Lesen der Laufwerke zeigt Prozent**: Wenn dieses Gerät die Bibliothek führt, zeigen Einstellungen und Start den Schritt, die Prozent und etwa, wie lange es noch dauert. Der erste Lauf zeigt keine Prozent, solange er die Dateien zählt; spätere Läufe schätzen nach dem letzten und sagen „etwa“. -> homebase
- **Eine große Bibliothek vom PC** zeigt auf Start, wie viel davon schon gelesen ist, solange die Bibliothek noch leer ist. -> sync

## news:0.56.0 | Deine Geräte über Tailscale finden
- **Über Tailscale gefunden**: Der PC findet dieses Gerät in deinem Tailscale-Netz, zu Hause oder unterwegs, und verknüpft es mit einem Tipp. Keine Adresse, kein Code. -> link
- **Ein Tailscale-Schlüssel, wenn du willst**: Mit einem Tailscale-Schlüssel nur zum Lesen findet das Handy deine anderen AniBoxen in Tailscale selbst (Einstellungen → Geräte und Verknüpfung → Automatisch verknüpfen). -> link
- **Der Code ist umgezogen**: Einen Code eintippen steht jetzt unter **Andere Wege zum Verknüpfen**, für Geräte, die nicht in deinem WLAN oder Tailscale-Netz sind. -> link

## news:0.55.0 | Geräte über dein Plex-Konto verknüpfen
- **Geräte mit meinem Plex-Konto verknüpfen**: Melde dich auf jedem Gerät einmal bei Plex an, unter Einstellungen → Geräte und Verknüpfung → Automatisch verknüpfen. AniBoxen mit demselben Plex-Konto verknüpfen sich dann im selben WLAN von selbst. Nur der Besitzer des Kontos zählt. -> link
- **Ein Beweis, nicht nur ein Name**: Jedes Gerät macht seinen eigenen Schlüssel, und Plex zeigt ihn unter Autorisierte Geräte als „AniBox Link“. Ein Gerät verknüpft sich nur, wenn das andere beweist, dass sein Schlüssel auf deinem Konto ist. „Höchstens verknüpfte Geräte“ und der Schlüsselverwalter gelten weiter. -> link
- **Aus Plex entfernt?** Ein so verknüpftes Gerät, das nicht mehr unter Autorisierte Geräte steht, zeigt „Entfernen?“. Nichts wird von selbst entfernt. -> link
- **Mein Tailscale-Netz zählt als Zuhause**: Immer annehmen gilt auch für Geräte, die über Tailscale fragen. -> link

## news:0.54.0 | Nach dem Deinstallieren: alter Sync-Ordner, verschwundene Geräte, ein verlorener Schlüsselverwalter
- **Ein alter Sync-Ordner auf einem Laufwerk oder einer Freigabe**: Auf Neuinstallation zurücksetzen kann dort die eigenen Einträge dieses Geräts entfernen oder den ganzen AniBox-Sync-Ordner, wenn kein anderes Gerät in den letzten 30 Tagen eine Kopie davon benutzt hat. Jede Datei steht da, bevor du Ja sagst. -> reset
- **In den Speicher dieses Geräts verschieben**: Einstellungen → Geräte und Verknüpfung → Sync-Ordner bietet das an, wenn dein Sync-Ordner auf einem Laufwerk oder in einem freigegebenen Ordner liegt. Andere Geräte, die den alten Ordner noch benutzen, behalten ihre Kopie. -> settings
- **Seit 30 Tagen nicht gesehen**: Ein verknüpftes Gerät, das 30 Tage nicht verbunden war, zeigt „Nicht mehr gesehen seit … Entfernen?“ (ein deinstalliertes Handy kann sich nicht abmelden). Nichts wird von selbst entfernt; den Hinweis kannst du ausblenden. -> link
- **Einen Schlüsselverwalter nicht mehr nutzen, der endgültig weg ist**: Wenn der Schlüsselverwalter 7 Tage nicht verbunden war, bietet Einstellungen → Geräte und Verknüpfung → Erweitert an, ihn nicht mehr zu nutzen. Jedes deiner anderen Geräte nimmt auf seinem eigenen Bildschirm mit 6 Ziffern an; dann wird der alte Verwalter entfernt und kein Gerät verwaltet mehr die Schlüssel. -> link
- **Zugriff zurücknehmen**: Auf Neuinstallation zurücksetzen hat Knöpfe, die die Seiten von Plex, MyAnimeList und AniList öffnen, auf denen du AniBox entfernst (nur für die, bei denen du angemeldet warst). -> reset

## news:0.53.0 | Sauber deinstallieren und neu installieren
- **Eine neue Installation startet sauber**: AniBox ist in keiner Android-Sicherung und keiner Übertragung von Handy zu Handy mehr. Deinstallieren und neu installieren bringt also nicht mehr den alten Sync-Ordner, die Einstellungen oder die Verknüpfung zurück. Kommen trotzdem Daten zurück, werden sie beim ersten Start gelöscht; ein Update behält alles. -> reset
- **Vor dem Deinstallieren auf Neuinstallation zurücksetzen**: Es kann deinen verknüpften Geräten sagen, dass sie dieses vergessen, und einen Sync-Ordner entfernen, den du auf ein Laufwerk verschoben hast. Außerdem gibt es die Ordner zurück, die du für Share my files gewählt hast, und leert die Reihe „Weiterschauen“ auf dem TV-Startbildschirm. -> reset
- **Link verlassen sagt es den anderen**: Sie bekommen einen neuen Link-Schlüssel ohne dieses Gerät (angehakt; ein Gerät, das die Schlüssel verwaltet, gibt diese Rolle zuerst ab). -> link
- **Ein neues Gerät fragt nach dem Passwort**: Eine Freigabe ohne gespeicherte Anmeldung wird nie von selbst als Gast geöffnet. -> start
- **Neu verknüpfen nach einer Neuinstallation**: Der alte Eintrag mit demselben Namen zählt nicht bei Höchstens verknüpfte Geräte, Immer annehmen gilt nur auf einem Gerät, das schon verknüpft ist, der alte Eintrag wird erst entfernt, wenn das neue Gerät verbunden ist, und ein Gerät ohne Bibliothek übernimmt die Bibliotheks-ID des Geräts, das eine hat. -> link

## news:0.52.1 | Jeden Ordner als Bibliothek wählen
- **Ordner durchsuchen…** in der Liste der Bibliotheken öffnet ein Laufwerk und geht mit der Fernbedienung oder dem Finger in die Ordner; dann **Diesen Ordner hinzufügen** bei dem Ordner mit deinen Serien oder Filmen. Vorher gab es nur die obersten Ordner der Laufwerke. -> homebase

## news:0.52.0 | Dein eigener Sync-Ordner, verknüpfte Geräte zeigen ihre Bibliotheken
- **Verknüpfte Geräte zeigen ihre Bibliotheken und ihren Sync-Ordner**: Einstellungen → Geräte und Verknüpfung zeigt bei jedem verknüpften Gerät seine Bibliotheken („Anime (812 Serien), Filme (40)“) und wo sein Sync-Ordner liegt. Ein ausgeschaltetes Gerät zeigt, was es zuletzt gesagt hat („Stand …“). Steht dort „Aktualisiere dort AniBox, um seine Bibliotheken zu sehen“, läuft dort ein älteres AniBox. -> link
- **Dein Sync-Ordner entsteht auf jedem Gerät von selbst**, in seinem eigenen Speicher: Bei der Einrichtung musst du keinen Ordner mehr wählen. Verknüpfte Geräte tauschen Bibliothek und Fortschritt über AniBox Link aus. **Einstellungen → Geräte und Verknüpfung → Sync-Ordner → Ändern…** verschiebt ihn: Jede Datei wird kopiert und geprüft, erst danach werden die alten Kopien gelöscht. Ältere Geräte nutzen weiter einen freigegebenen Ordner wie bisher. -> settings
- **Zwei Links zusammenlegen**: Sind beide Geräte schon mit anderen verknüpft, tippe auf **Die zwei Links zusammenlegen**. Dieses Gerät und die mit ihm verknüpften Geräte kommen in den anderen Link; das andere Gerät fragt dich vorher, immer. -> link
- **Dein altes Gerät ersetzen**: Verknüpft sich ein Gerät unter demselben Namen neu (nach einem Zurücksetzen oder einer Neuinstallation), kann es den Platz des alten einnehmen: Die Frage zum Annehmen hat ein Kästchen „Das ist dein altes …: das alte entfernen“, und die Geräteliste zeigt **Altes …? Entfernen**. -> link
- **Bibliotheken selbst wählen**: Die Festplatten an diesem Gerät nutzen zeigt die Ordner der Laufwerke, nichts ist angehakt. **Speichern** speichert nur; **Jetzt lesen** liest sie ein. -> settings

## news:0.51.0 | Einstellungen in 8 Gruppen
- Die Einstellungen haben dieselben 8 Gruppen wie am PC: Bibliothek, Sperren, Anschauen, Geräte und Verknüpfung, Fernseher, Serien-Infos, Konten und Plex, AniBox und extra **Werkzeuge und Reparaturen**. Auf dem Handy hat jede Gruppe eine eigene Seite, oben steht ein kurzer Stand; auf dem Fernseher stehen die Gruppen als Liste neben der Seite. -> settings
- **Einstellung suchen** auf dem Handy findet eine Zeile über ihren Namen. -> settings
- Ein Schalter, **Neuere und erweiterte Einstellungen zeigen** (Einstellungen → AniBox), ersetzt den einfachen Modus und Labs. Der spoilerfreie Modus hat eine eigene Zeile unter Anschauen. -> settings
- **Passwörter der Freigaben vergessen…** (vorher Neu anmelden) und die Adressen der Geräte stehen jetzt unter Geräte und Verknüpfung → Erweitert, und Vergessen fragt vorher. Abmelden bei Plex fragt jetzt auch vorher. -> settings

## news:0.50.0 | Schlüsselverwalter nur mit Ja
- **Dieses Gerät verwaltet die Schlüssel** fragt jetzt zuerst. Gibt es einen Schlüsselverwalter, muss er der Übergabe zustimmen. Gibt es noch keinen, muss der PC zustimmen, der zuerst im Link war (dann das Shield, dann das Handy, mit dem sich die anderen verknüpft haben). Beide Bildschirme zeigen dieselben 6 Ziffern. -> link
- Ein Gerät, das sich ohne dieses Ja selbst zum Schlüsselverwalter macht, wird abgelehnt. Aktualisiere alle Geräte: ältere geben die Schlüssel weiter ohne zu fragen. -> link

## news:0.49.0 | Höchstens verknüpfte Geräte
- **Einstellungen → AniBox Link → Höchstens verknüpfte Geräte**: so viele Geräte darf dein Link höchstens haben. Am Anfang keine Grenze. Ist er voll, können sich keine neuen Geräte verknüpfen; schon verknüpfte bleiben immer. -> link
- Wer sie festlegt: der Schlüsselverwalter; ohne ihn der PC, der zuerst im Link war, dann das Shield, dann das Handy, mit dem sich die anderen verknüpft haben. Aktualisiere alle Geräte: ältere beachten die Grenze nicht. -> link

## news:0.48.0 | Sichereres Verknüpfen
- Verknüpfen mit einem Tipp zeigt **6 Ziffern**, die niemand dazwischen fälschen kann. Aktualisiere AniBox auf allen Geräten: ein Tipp geht nur zwischen 0.48 / 1.78 und neuer. -> link
- **Immer annehmen** gilt nur zu Hause und nur für Geräte in deinem Heimnetz; **überall annehmen** gilt 10 Minuten. Am Fernseher ist **Ablehnen** zuerst ausgewählt. -> link
- Ein Code gilt einmal, und nach 5 falschen Codes gibt es 10 Minuten lang keinen neuen. -> link
- Zwei Geräte, die beide schon eigene verknüpfte Geräte haben, verknüpfen sich nicht mehr miteinander. -> link
- Von überall verknüpfen: das Handy macht in der Tasche weiter, Stopp geht während der Suche, und Ausschalten schließt den Code. -> link

## news:0.47.0 | Von überall verknüpfen
- Die erste Verknüpfung braucht nicht mehr dasselbe WLAN: **Einstellungen → AniBox Link → Von überall verknüpfen** zeigt 10 Minuten lang einen 12-stelligen Code; gib ihn auf dem anderen Gerät ein, in jedem Netz. Bis du drückst, ist es aus, und er gilt einmal. -> link

## news:0.46.0 | Verknüpfen mit einem Tipp
- Geräte im selben Netz verknüpfen sich mit einem Tipp: **Mit … verknüpfen** antippen, der andere Bildschirm fragt **Mit … verknüpfen?** mit 4 Ziffern zum Vergleichen. Dort **Annehmen** drücken. Der 6-stellige Code geht weiter. -> link
- Neu unter **Einstellungen → Handys, PCs und Fernseher**: **Wenn ein anderes Gerät verknüpfen will**: **Mich fragen** oder **Immer annehmen**, nur zu Hause oder überall. -> link
- **Umbenennen**: wie deine anderen Geräte dieses nennen, an derselben Stelle. -> link

## news:0.45.0 | Auf Neuinstallation zurücksetzen
- **Einstellungen → Auf Neuinstallation zurücksetzen** startet AniBox auf diesem Gerät wie frisch installiert. Deine Videos bleiben, Downloads auch, wenn du es anhakst. -> reset
- Einen Download, einen freigegebenen Ordner, eine Anmeldung oder einen Schlüssel entfernen fragt jetzt vorher nach. -> downloads

## news:0.44.2 | Updates vor der Einrichtung
- Der erste Bildschirm zeigt schon vor der Einrichtung die Version und **Look for an update**, so lässt sich ein neues AniBox gleich dort installieren. Einmal am Tag schaut er auch von selbst. -> updates

## news:0.44.1 | Das Verbinden-Fenster passt auf den Fernseher
- **Handy oder PC verbinden** zeigt auf dem Fernseher QR-Code, Name und Code links, immer ganz sichtbar, und den Rest rechts (dort lässt es sich blättern). Auf dem Handy bleibt es wie bisher. -> link
- Behoben: Auf der Shield brach **Jetzt lesen** mit einer roten Zeile ab, in der nur „…home.Extras“ stand, deshalb wurde die Bibliothek auf dem Gerät seit 0.38.0 nicht mehr aktualisiert. Ein Muster für die Namen von Extras war so geschrieben, dass Android es ablehnt. Fehler dort sagen jetzt in Worten, was passiert ist. -> homebase
- Den AniBox-Sync-Ordner auf einer Freigabe von Hand wählen: Ordner öffnen und auf **Diesen Ordner nutzen** tippen, das geht jetzt immer, auch solange der Ordner noch leer ist. Die Bibliothek erscheint, sobald das Gerät, das sie führt, einmal gescannt hat. -> sync

## news:0.44.0 | Verknüpfen ohne Bibliothek, mehrere Ordner teilen
- Zum Verknüpfen braucht es keine Bibliothek mehr: Ein Gerät ohne Bibliothek zeigt **Mit … verknüpfen**, und **Einstellungen → Handy oder PC verbinden** hat **Mit einem anderen Gerät verknüpfen**, um den Code vom anderen Bildschirm einzutippen. Die Einrichtung zeigt auch den eigenen Code dieses Geräts. -> link
- **Meine Dateien teilen** nimmt mehrere Ordner: **Ordner hinzufügen** fügt einen weiteren hinzu, jeder hat sein eigenes **Entfernen**. -> sync

## news:0.43.0 | Ein Schlüsselhüter für AniBox Link
- Neuer Schalter bei AniBox Link: **Dieses Gerät verwaltet die Schlüssel**. Schalte ihn bei einem Gerät ein, das meist an ist, etwa beim Shield. Dann kann nur dieses Gerät einen neuen Link-Schlüssel ausgeben, und ein verlorenes Handy kann keinen fälschen, auch nicht für ein Gerät, das beim Entfernen aus war. -> away
- Nur ein Gerät verwaltet die Schlüssel: Schaltest du es woanders ein, wandert die Aufgabe dorthin (das alte Gerät muss erreichbar sein). Ist der Schalter überall aus, funktioniert die Verbindung wie bisher. Ist der Schlüsselhüter für immer weg, verbinde deine Geräte noch einmal. -> away

## news:0.42.0 | Vier offene Punkte behoben
- Ein aus einer Sicherung wiederhergestelltes Handy behält jetzt seine Einstellungen und den Sync-Ordner (es fragt nur das Passwort der Freigaben noch einmal ab) und macht trotzdem eine eigene ID und Verbindung. -> sync
- **Entfernen** bei AniBox Link: Geräte, die gerade aus waren, bekommen den neuen Schlüssel, sobald sie wieder da sind (innerhalb von 30 Tagen), und das entfernte Gerät kann sich nicht als eines davon ausgeben. -> away
- AniBox Link funktioniert jetzt auch über **IPv6** und erreicht deine Geräte so an mehr Mobil- und Heimanschlüssen. Nach diesem Update musst du nichts neu verbinden. -> away

## news:0.41.0 | Korrekturen aus einer vollständigen Prüfung
- **AniBox Link**: Die Shield kann ihren Router-Port jetzt wirklich öffnen, der Verbindungscode lässt sich nicht aus einem Mitschnitt ermitteln, ein Link, der auf einer Seite abriss, heilt sofort, und „Link anlassen" funktioniert auch auf Handys. Aktualisiere alle Geräte zusammen und verbinde sie einmal neu. -> away
- Abspielen: **Nochmal versuchen** klappt, wenn schon die erste Folge nicht startet, ein Kanal kurz vor Folgenende markiert sie nicht mehr als gesehen, und das Speichern der Stelle lässt das Bild nicht mehr ruckeln. -> sync
- Der Sync-Ordner: Kopien wachsen nicht mehr endlos, die Shield behält die Serien des PCs aus Bibliotheken, die sie nicht scannt, eine Festplatte, die beim Scan kurz hängt, lässt keine Serien mehr verschwinden, und Handys legen keine Sicherungskopie mehr auf ihrer SD-Karte an. -> sync
- Ein neues Handy aus einer Sicherung bekommt seine eigene Kennung und seinen eigenen Link statt der des alten Handys. Mehr Texte auf Deutsch. -> sync

## news:0.40.0 | AniBox Link: deine Geräte von überall
- **AniBox Link**: Handy, Shield und PC erreichen sich aus jedem Netz, eingebaut und kostenlos: keine VPN-App, kein Konto. Einmal per QR-Code oder 6-stelligem Code verbinden übergibt den Link-Schlüssel; nie verbundene Geräte bekommen keine Antwort. -> away
- Die Shield lässt den Link an, bittet den Router um einen Port und reicht Daten für deine anderen Geräte weiter. Dein Handy nutzt ihn, solange AniBox offen ist (und für einen laufenden Download). -> away
- **Einstellungen → AniBox Link** zeigt deine verbundenen Geräte und wie jedes erreicht wird, **Entfernen** sperrt ein verlorenes Handy aus. Vor dieser Version verbundene Geräte müssen einmal neu verbunden werden. -> away

## news:0.39.0 | Extras online und YouTube
- Die **Extras** einer Serie zeigen auch ihren offiziellen Trailer, PVs und Openings und Endings ohne Abspann auf YouTube, soweit der PC sie gefunden hat. Tippen öffnet sie in der YouTube-App; nichts wird heruntergeladen. Ist am PC **Show missing extras** an, steht bei denen, die nicht in deinen Ordnern sind, „fehlt“. -> show
- **Wo streamen** zeigt immer **YouTube**: kostenlos auf offiziellen Kanälen (laufen evtl. nicht in jedem Land) und zum Leihen oder Kaufen, wo YouTube es anbietet, nach der Wahl am PC. -> where

## news:0.38.0 | Extras: Openings, Trailer und Bonusvideos
- Die Seite einer Serie hat eine Reihe **Extras**: Openings und Endings ohne Abspann, Trailer und PVs, Bonusvideos. Tippen spielt es ab; nichts wird als gesehen markiert und danach läuft nichts weiter. Die Karten in der Bibliothek zeigen „12 Folgen + 3 Extras“. -> show
- Sie kommen vom PC (1.66), und **Die Shield führt die Bibliothek** findet sie auch auf den Laufwerken (Ordner wie NCOP, Trailers, Bonus, Extras und Namen wie NCOP1, PV2, „-trailer“). Sie zählen nie als Folgen. -> homebase

## news:0.37.0 | Serien: eine pro Ordner oder jeder Videoordner
- **Bibliotheken …** hat pro Bibliothek eine neue Wahl **Serien**, wie am PC: **Eine pro Ordner** (alles unter dem Ordner einer Serie gehört zu ihr) oder **Jeder Videoordner** (jeder Ordner mit Videos ist eine eigene Serie, Staffelordner bleiben bei ihrer Serie). Beim ersten Mal folgt sie der Wahl am PC. -> homebase

## news:0.36.4 | Geteilten Ordner entfernen
- **Einstellungen → Meine Dateien teilen → Ordner entfernen** nimmt den geteilten Ordner wieder heraus. Das Teilen geht aus, und deine anderen Geräte sehen seine Videos nach ihrem nächsten Abgleich nicht mehr. Im Ordner wird nichts geändert. -> sync

## news:0.36.3 | Ohne PC starten klappt
- **Ohne PC starten** und **AniBox-Sync-Ordner hier anlegen** funktionieren jetzt. Die Ursache, gefunden mit deiner Fehlerinfo: Eine von AniBox' Regeln für Ordnernamen war so geschrieben, dass Android sie nicht lesen kann, deshalb brach das Lesen der Laufwerke ab, bevor es anfing.
- **Fehlerinfo kopieren** neben **Fehlerinfo senden** (beim Einrichten und in den Einstellungen): Der Bericht kommt in die Zwischenablage und lässt sich überall einfügen.

## news:0.36.2 | Einrichten ohne PC
- **Ordner auswählen** und **Ohne PC starten** beenden die App nicht mehr. Geht ein Schritt schief, steht der Grund auf dem Bildschirm und **Fehlerinfo senden** gleich daneben.
- Ein **AniBox Sync**-Ordner, der angelegt wurde, aber noch leer ist, wird gefunden und genutzt, statt einen zweiten anzulegen.
- Die Texte beim Einrichten setzen keinen PC mehr voraus: Die Shield oder ein Handy kann die Bibliothek selbst führen.
- Wurde AniBox beim letzten Mal unerwartet beendet, bietet es beim nächsten Öffnen **Fehlerinfo senden** an. Der Bericht liegt auch im AniBox-Sync-Ordner unter reports, damit der PC ihn öffnen kann.

## news:0.36.1 | Verbinden-Fenster und Adressen
- **Handy oder PC verbinden** auf einem hochkant gehaltenen Handy: Der QR-Code steht oben, Name, Adresse und Code darunter, statt einer schmalen Spalte mit Buchstaben für Buchstaben umbrochenen Wörtern. -> link
- **Einstellungen → Adressen der Geräte**: Ist ein Gerät unter einer Adresse eingetragen, wählst du, ob sie die **Adresse im Heimnetz** oder die **Tailscale-Adresse** ist (oder **Keine davon**), statt sie noch mal einzutippen. -> addresses

## news:0.36.0 | Jedes Gerät ein Host
- Ist der Sync-Ordner nicht erreichbar, probiert AniBox jetzt die anderen Kopien, die es kennt, und sagt, welche es nutzt. Ist keine erreichbar, nutzt es die eigene Kopie dieses Geräts und schickt später, was du geschaut hast. -> sync
- Die Shield hält eine **Sicherungskopie** des Sync-Ordners auf ihrem ersten Laufwerk, wenn der Sync-Ordner auf einem anderen Gerät liegt (Einstellungen, Schalter standardmäßig an). -> homebase
- Liegen die Dateien einer Serie auf mehreren Geräten, steht bei jeder Folge das Gerät, und was auf einem gerade ausgeschalteten Gerät liegt, ist grau. Die Bibliothek hat einen Filter **Läuft jetzt**. -> library
- Folgen auf den eigenen Platten des PCs laufen hier jetzt auch, solange AniBox auf dem PC offen ist und **Share my files** an. -> library
- **Meine Dateien teilen** auf diesem Gerät (Einstellungen, aus, bis du es einschaltest): Wähle einen Ordner, und deine anderen Geräte spielen seine Videos, solange AniBox hier offen ist, unter „From <dieses Gerät>“. Nur zu Hause oder über dein Tailscale. -> sync

## news:0.35.2 | Verbinden, geprüft vom anderen Gerät
- **Handy oder PC verbinden**: Den Code prüft jetzt das Gerät, das ihn zeigt, während du ihn eingibst. Niemand im WLAN kann ihn mehr herausfinden, und nach 5 falschen Versuchen erscheint ein neuer Code. Aktualisiere alle Geräte: ältere Versionen können sich nicht mehr mit dieser verbinden. -> link

## news:0.35.1 | Korrekturen aus der letzten Prüfung
- **Handy oder PC verbinden** zeigt bei jedem Öffnen einen neuen Code; er gilt nur, solange dieser Bildschirm offen ist. Ein falscher Code wird jetzt auch so genannt. Drehst du das Handy, bleibt der Code gleich, und zwei Geräte, die sich als dasselbe ausgeben, werden abgelehnt. -> link
- **Abspielen** folgt einem geänderten „Filler-Folgen überspringen“ sofort. Videos mit 29,97 fps schalten den Fernseher auf 59,94 Hz. -> player

## news:0.35.0 | Filler, spoilerfrei und 24 Hz
- Filler- und Rückblick-Folgen werden markiert, und in den Einstellungen kannst du sie überspringen, ebenso Rückblicke und Vorschauen. Die Serienseite sagt, wie viel noch fehlt. -> skip
- **Spoilerfrei** blendet Titel und Bilder noch nicht gesehener Folgen aus. **Labs** blendet die neueren Extras aus. -> show
- Untertitel-Timing pro Serie: −0,1 s / +0,1 s in der Untertitelliste des Players. **Info** im Player zeigt Decoder, ausgelassene Bilder und den Puffer. -> player
- Auf dem Fernseher schaltet **Bildrate des Fernsehers anpassen** für Anime auf 24 Hz, damit Kameraschwenks nicht ruckeln. -> player
- Beim Verbinden gibst du den 6-stelligen Code des anderen Geräts ein; das beweist, dass es deins ist. Intelligente Downloads merken sich, was du bei geschlossener App gesehen hast. -> link

## news:0.34.0 | Korrekturen aus der letzten Prüfung
- Ein Profil ohne Emoji oder Foto zeigt ein Personen-Symbol statt eines Buchstabens. -> profiles
- Beim Verbinden steht da, wo eine Bibliothek gefunden wurde, und ein 6-stelliger Code sagt, wenn noch kein Gerät gesehen wurde. -> link
- Kinderprofile können Serien und Sammlungen nicht für alle ändern, und ein Profil mit PIN blendet die Watch-Next-Zeile auf dem Startbildschirm des Fernsehers aus. -> profiles
- Intelligente Downloads zählen, was das gewählte Profil gesehen hat. Der Filmabend sagt, warum er nicht starten konnte, und die Grenze zählt pro Handy. -> downloads

## news:0.33.0 | Leichter verbinden
- Die Shield findet ihre eigenen Laufwerke jetzt sofort. Laufwerk und Ordner wählst du aus einer Liste, statt sie einzutippen. -> link
- **Einstellungen → Handy oder PC verbinden** zeigt einen QR-Code und einen 6-stelligen Code. Handy, Shield und PC finden sich in deinem WLAN. -> link

## news:0.32.1 | Version im Dateinamen
- Die App-Datei jedes Release trägt jetzt die Version im Namen, z. B. AniBox-0.32.1.apk. AniBox.apk gibt es weiter, damit die Downloader-Adresse und Updates in den Einstellungen funktionieren. -> updates

## news:0.32.0 | Mehr wie das und Überrasch mich
- Die Seite einer Serie endet mit **Mehr wie das**: Serien, die AniList empfiehlt, deine zuerst, mit Alle, Auf meinem Server, Neu für mich oder Server + meine Dienste. Deine Wahl bleibt. -> show
- Der Würfel oben auf der Startseite und in der Bibliothek wählt zufällig eine Serie aus den Bibliotheken, die du aussuchst. -> surprise

## news:0.31.0 | Entdecken, Stimmen, Reihenfolge und Filmabend
- Die Startseite zeigt, was diese Staffel neu ist und was AniList wegen beendeter Serien empfiehlt; unter Entdecken gibt es jede Staffel und dein Jahr. -> extras
- Die Seite einer Serie zeigt Figuren mit ihren Stimmen, einen Trailer und das ganze Franchise in der richtigen Reihenfolge mit dem, was als Nächstes kommt. -> show
- Filmabend auf dem Shield (Einstellungen): Freunde scannen einen Code, wählen Folgen im Browser ihres Handys, und die laufen nach dem, was gerade läuft. -> extras

## news:0.30.0 | Dein Profil, dein Aussehen, Verlauf und mehrere Serien auf einmal
- Die Startseite begrüßt dich mit Bild, Rahmen und Banner deines Profils vom PC. Tipp darauf für deine Profilseite mit ein paar Zahlen. -> profiles
- Hell oder dunkel, größere Schrift und einfacher Modus pro Profil auf diesem Gerät (Einstellungen → Aussehen). Der einfache Modus blendet Prüfen und die Sperren aus. -> profiles
- Halte in der Bibliothek ein Poster gedrückt, um mehrere Serien auszuwählen: Titel, Sperre, gesehen, Sammlung ändern, vor einem Kinderprofil verstecken, Zuordnungen prüfen oder sehen, welchen deine Untertitelsprachen fehlen. -> library
- Eigene Sammlungen anlegen, umbenennen, anheften und löschen, und die Bibliothek nach Sammlung filtern. -> library
- Der Verlauf zeigt, was du auf diesem Gerät geändert hast, mit Rückgängig. -> review
- Auf der Seite einer Serie: Titelsprache, Sammlungen, Nochmal ansehen (eine Folge, danach nichts) und Ab hier neu anfangen. -> show

## news:0.29.0 | Titel, die du am PC gewählt hast
- Eine Titelsprache, die du am PC für eine Serie wählst (Romaji, Englisch oder Deutsch), erscheint jetzt auch hier, auch wenn das Shield die Bibliothek selbst führt. Der zweite Titel unter dem Namen einer Serie und in den Info-Dateien für Plex ist Romaji, nie japanische Schrift. -> show

## news:0.28.1 | Dein eigener Signaturschlüssel
- AniBox ist jetzt mit deinem eigenen Schlüssel signiert. Deinstalliere das ältere AniBox einmal auf jedem Gerät und installiere dann dieses; danach laufen Updates wieder normal. -> updates

## news:0.28.0 | Zwei Untertitelsprachen
- **Zweite Untertitelsprache** unter Einstellungen → Player: eine zweite Sprache oben, die normalen Untertitel unten, wenn die Folge beide hat. In der Untertitelliste des Players wechselst du zwischen einer und zwei. -> player

## news:0.27.0 | Dein Untertitel-Aussehen
- **Aussehen der Untertitel** unter Einstellungen → Player: Größe, Position, Schrift, Farbe und Hintergrund schlichter Untertitel, dieselbe Auswahl wie am PC. -> player

## news:0.26.0 | Schlauer auf TV und Handy
- Auf dem TV: deine Serien in der Reihe **Weiterschauen** auf dem Startbildschirm des Shield; auswählen und es geht weiter. -> player
- **Sprachsuche**: das Mikrofon in der Bibliothekssuche, auf dem TV die Mikrofontaste der Fernbedienung. -> library
- **Schlaue Downloads** halten die nächsten Folgen auf dem Handy und löschen gesehene (Einstellungen). -> downloads
- Ein **Hinweis**, wenn neue Folgen einer Serie kommen, die du schaust. -> extras
- **AniSkip**-Openings für Folgen ohne Sprungmarken und ein **Schärferes Bild** (Anime4K) unter Einstellungen → Player. -> skip
- Ein **Erster Test** in den Einstellungen: jeden Schritt probieren und einen Bericht senden. -> checksetup

## news:0.25.0 | Wo streamen
- **Wo streamen**: welche Streamingdienste in deinem Land eine Serie haben, auf ihrer Seite, in der Suche und auf Home. -> where
- Der **Filter** der Bibliothek kann nur zeigen, was bei deinen Diensten läuft. -> where

## news:0.24.0 | Hilfe in der App
- Eine Seite **Hilfe** mit allen Themen, für TV und Handy. -> start
- Das **?** neben dem Seitentitel öffnet die Hilfe zu dieser Seite; auf dem TV auch die Menütaste der Fernbedienung. -> library
- Hilfe auf Englisch und Deutsch, nach der Sprache des Geräts.
