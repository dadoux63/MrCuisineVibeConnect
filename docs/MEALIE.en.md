# Mealie recipes: what Toque reads in the steps

[Français](MEALIE.md)

When the robot is linked to your [Mealie](https://mealie.io) server (*Settings › Recipes › Mealie*), Toque
reads each step's text for a robot setting or a weighing and **suggests** it. A suggested setting never
starts by itself: the recipe page marks it "to check", and guided cooking asks you to confirm it before
it runs. Toque is careful: when in doubt, it suggests nothing.

## A robot setting

One setting per step, written like on a cooking robot: `5 min/100 °C/speed 1`, `10 sec/speed 5`.

| What | Words understood |
|---|---|
| Duration | `h`, `hr`, `min`, `mn`, `s`, `sec`, `seconds`, `heures`, `Std`, `Sek`, `seg`, `minuti`… ; `1 h 30`, `1 min 30 s`, `1h30` ; a range (`2-3 min`) gives its smaller value |
| Speed | `speed`, `vitesse`, `vit`, `Stufe`, `vel`, `velocidad`, `velocitat`, `velocità` + a number from 1 to 10 (`2.5` is rounded down) |
| Temperature | `100 °C`, `100°`, `100 degrés`, `degrees`, `Grad`, `grados`, `graus`, `gradi` (no °F) |
| Reverse | `reverse`, `inverse`, `sens inverse`, `CCW`, `counter-clockwise`, `anticlockwise`, `antihoraire`, `Linkslauf`, `Gegenlauf`, `giro inverso`, `giro a la izquierda`, `gir invers`, `antiorario`, `↺` `⟲` `↶` |
| Whisk | `whisk`, `butterfly`, `fouet`, `Rühraufsatz`, `Schmetterling`, `mariposa`, `papallona`, `farfalla` (not when the sentence says to remove it) |
| Turbo | `Turbo`, with `3 times`, `3 fois`, `3x`, `x3`, `3 pulses`, `3 mal`… |
| Programs | `knead mode`, `dough mode`, `mode pétrin`, `Teigmodus`, `modo amasar`… ; `steam mode`, `mode vapeur`, `Dampfgarmodus`… ; `browning mode`, `mode rissoler`, `Anbratmodus`… + a duration |

Not suggested: two speeds in a step, a speed and a Turbo together, `Varoma`, °F, "soft" speeds, a
manual cooking without a written speed, a setting your robot cannot do.

## A weighing

`Add 20 g olive oil` or `Ajouter 20 g d'huile d'olive` becomes a weighing step of 20 g with the scale,
when the step has no robot setting and:
- it holds **one** quantity in `g`/`kg` (`grams`, `grammes`, `Gramm`, `gramos`…), from 1 g to 3 kg, no range;
- the quantity comes right after a verb that puts something in the bowl: `add`, `put`, `ajouter`, `verser`,
  `mettre`, `incorporer`, `zugeben`, `geben`, `hinzufügen`, `añadir`, `echar`, `afegir`, `abocar`, `aggiungere`,
  `versare`… (not "pour", which in French also means "for").

The name weighed is what follows the quantity, up to "in the bowl" or the end of the sentence.
