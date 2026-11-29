# Recettes Mealie : ce que Toque lit dans les étapes

[English](MEALIE.en.md)

Quand le robot est relié à votre serveur [Mealie](https://mealie.io) (*Réglages › Recettes › Mealie*),
Toque lit le texte de chaque étape pour y trouver un réglage du robot ou une pesée, et le **propose**. Un
réglage proposé ne part jamais tout seul : la fiche le marque « à vérifier » et la cuisson guidée vous
demande de le confirmer avant de le lancer. Toque est prudent : dans le doute, il ne propose rien.

## Un réglage du robot

Un seul réglage par étape, écrit comme sur un robot de cuisine : `5 min/100 °C/vitesse 1`, `10 sec/vitesse 5`.

| Quoi | Mots compris |
|---|---|
| Durée | `h`, `min`, `mn`, `s`, `sec`, `secondes`, `heures`, `Std`, `Sek`, `seg`, `minuti`… ; `1 h 30`, `1 min 30 s`, `1h30` ; une fourchette (`2-3 min`) donne sa plus petite valeur |
| Vitesse | `vitesse`, `vit`, `speed`, `Stufe`, `vel`, `velocidad`, `velocitat`, `velocità` + un nombre de 1 à 10 (`2,5` est arrondi en dessous) |
| Température | `100 °C`, `100°`, `100 degrés`, `degrees`, `Grad`, `grados`, `graus`, `gradi` (pas de °F) |
| Sens inverse | `inverse`, `sens inverse`, `reverse`, `CCW`, `counter-clockwise`, `anticlockwise`, `antihoraire`, `Linkslauf`, `Gegenlauf`, `giro inverso`, `giro a la izquierda`, `gir invers`, `antiorario`, `↺` `⟲` `↶` |
| Fouet | `fouet`, `whisk`, `butterfly`, `Rühraufsatz`, `Schmetterling`, `mariposa`, `papallona`, `farfalla` (pas quand la phrase dit de le retirer) |
| Turbo | `Turbo`, avec `3 fois`, `3x`, `x3`, `3 impulsions`, `3 times`, `3 mal`… |
| Programmes | `mode pétrin`, `programme pétrir`, `knead mode`, `Teigmodus`, `modo amasar`… ; `mode vapeur`, `steam mode`, `Dampfgarmodus`… ; `mode rissoler`, `browning mode`, `Anbratmodus`… + une durée |

Pas de proposition : deux vitesses dans une étape, une vitesse et un Turbo ensemble, `Varoma`, °F, les
vitesses « soft », une cuisson manuelle sans vitesse écrite, un réglage que votre robot ne sait pas faire.

## Une pesée

`Ajouter 20 g d'huile d'olive` ou `Add 20 g olive oil` devient une étape de pesée de 20 g avec la
balance, quand l'étape n'a pas de réglage du robot et :
- qu'elle contient **une seule** quantité en `g`/`kg` (`grammes`, `grams`, `Gramm`, `gramos`…), de 1 g à 3 kg, sans fourchette ;
- que la quantité vient juste après un verbe qui met quelque chose dans le bol : `ajouter`, `verser`, `mettre`,
  `incorporer`, `add`, `put`, `zugeben`, `geben`, `hinzufügen`, `añadir`, `echar`, `afegir`, `abocar`,
  `aggiungere`, `versare`… (pas « pour » : « pour 500 g de pâte » ne demande pas de peser).

Le nom pesé est ce qui suit la quantité, jusqu'à « dans le bol » ou la fin de la phrase.
