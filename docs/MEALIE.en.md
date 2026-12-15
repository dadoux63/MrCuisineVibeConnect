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
  `versare`… (`pour` only when the step reads as English, e.g. `Pour 200 g milk into the bowl`: it means "for" in French). In German the verb may also come last, after
  the quantity: `200 g Mehl zugeben`, `50 g Butter hinzufügen`, `200 g Mehl in den Mixtopf geben`, `200 g Mehl einrühren`, `100 g Eiweiß unterheben`.

The name weighed is what follows the quantity, up to "in the bowl" or the end of the sentence.

## Writing steps in Mealie so Toque understands them

Nothing to install or configure in Mealie: Toque only reads the **text of each instruction** (*Instructions*
in the recipe editor, or the `recipeInstructions` of an imported recipe). There is no special field or
syntax. To get guided cooking on every recipe:

- one action per step, with the setting written as above, e.g. `Chop the onion, 5 sec/speed 5.` or
  `Cook 10 min/100 °C/speed 1.`;
- for a weighing, start with a verb and put the quantity right after it: `Add 200 g flour.`;
- imported recipes (website scrapers) usually have no settings; edit the steps once in Mealie and the next
  sync (nightly, or on demand) picks them up;
- if a step is not understood, nothing is suggested and it is shown as plain text. Nothing is ever started
  without your confirmation.

You can also set the setting on the robot itself (*owner's setting*, from the recipe page or a paired phone)
without touching the Mealie recipe, which stays read-only; see [COMPANION.md](COMPANION.md).
