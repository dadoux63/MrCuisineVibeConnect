# Writing recipes in a file

*Français : [RECIPES.md](RECIPES.md)*

A Toque recipe is a **JSON** file (not YAML): a title, ingredients and a list of steps. Each step has a
text, and can have a weighing and a machine setting. You write it with any text editor, then import it
on the robot.

The easiest way to start: write a recipe on the robot (*Recipes › +*), export it (*Settings › Recipes › My recipes ›
Export*: file `Download/toque-mes-recettes.json`), and start from that file.

## The file

```json
{
  "format": "toque-recettes-1",
  "recipes": [
    { "title": "…", "steps": [ … ] }
  ]
}
```

The word `toque-recettes-1` must be in the file: that is how it is recognised. One file can hold several
recipes.

## A recipe

| Field | Required | Content |
|---|---|---|
| `title` | yes | the recipe's name |
| `id` | no | identifier; without it, it is made from the title. Importing the same `id` again **updates** the recipe |
| `category`, `tags` | no | category (text) and keywords (list of texts) |
| `servings` | no | number of people |
| `prepMinutes`, `totalMinutes` | no | preparation time and total time, in minutes |
| `difficulty` | no | 1, 2 or 3 |
| `notes` | no | a free note |
| `ingredients` | no | groups: `{"group": "For the dough", "items": [...]}`; each ingredient is either a text (`"500 g flour"`) or `{"qty": "500", "unit": "g", "name": "flour", "note": ""}` |
| `steps` | yes | the list of steps, in order |

## A step

```json
{ "text": "Add the milk.", "weigh": { "label": "milk", "grams": 1000 } }
{ "text": "Heat it.", "machine": { "program": "manuel", "seconds": 600, "tempC": 80, "speed": 1 } }
```

- `text`: what the screen shows.
- `weigh` (optional): the scale shows the amount to reach (`grams`) and beeps when it is reached.
- `machine` (optional): the setting the *Start* button sends.

| `machine` field | Content |
|---|---|
| `program` | `manuel` (manual), `petrir` (knead), `vapeur` (steam), `rissoler` (toast), `turbo`; on the Smart only: `mixer`, `smoothie`, `sous-vide`, `mijoter` (slow cook), `fermenter` (ferment) |
| `seconds` | duration in seconds |
| `tempC` | temperature in °C (`manuel` and the Smart's heated programs); 0: no heating |
| `speed` | speed 0 to 10 (`manuel`) |
| `reverse` | `true`: reverse rotation (speed 3 at most) |
| `accessory` | `blade` (default) or `whisk` (speed 4 at most) |
| `pulses` | `turbo`: suggested number of pulses |

Settings follow the rules of your robot's *Manual cooking* screen: only its temperatures (37, 45, 50… in
steps of 5 on the Connect; the Smart also has 40 °C), speed 3 at most while heating, 5 s to 99 min (15 min at
most above speed 6).

## What is not there, on purpose

No loops, no conditions, no "while": a recipe is a list of steps, and each setting goes through the same
safety rules as on the robot's screen before it starts. A step's time counts **from the start, heating
included**: to "heat to 75 °C, then hold 5 minutes", write two steps, the first long enough to heat up. Only
steaming waits for the boil before counting (*Settings › Preheat before steaming*).

## Example: pasteurising milk

```json
{
  "format": "toque-recettes-1",
  "recipes": [
    {
      "id": "pasteurised-milk",
      "title": "Pasteurised milk",
      "servings": 4,
      "totalMinutes": 20,
      "ingredients": [{ "group": "", "items": ["1 L raw milk"] }],
      "steps": [
        { "text": "Pour the milk into the bowl.", "weigh": { "label": "milk", "grams": 1030 } },
        { "text": "Heat while stirring gently.", "machine": { "program": "manuel", "seconds": 720, "tempC": 75, "speed": 1 } },
        { "text": "Hold 5 minutes at 75 °C.", "machine": { "program": "manuel", "seconds": 300, "tempC": 75, "speed": 1 } },
        { "text": "Pour into clean bottles and cool quickly." }
      ]
    }
  ]
}
```

## Putting the file on the robot

1. Copy the file into the robot's `Download` folder, for example:
   `adb push milk.json /sdcard/Download/`
2. On the robot: *Settings › Recipes › My recipes › Import*. Every Toque recipe file in `Download` is read; a recipe
   already there (same `id`) is updated.
3. The recipes arrive in *My recipes*. **Each imported machine setting has to be checked once on the robot**
   before its first start, whatever the file says. A setting outside the rules is imported, but it will have
   to be adapted when cooking.

Other ways to write recipes: the robot's editor, Toque Compagnon (phone), the site
[toqueapp.org](https://toqueapp.org), or a [Mealie](MEALIE.en.md) server. For an app that sends recipes over
the network: the Companion API (`POST /api/recipes`, see [COMPANION.md](COMPANION.md)).
