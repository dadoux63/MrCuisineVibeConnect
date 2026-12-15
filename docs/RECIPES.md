# Écrire ses recettes dans un fichier

*English: [RECIPES.en.md](RECIPES.en.md)*

Une recette Toque est un fichier **JSON** (pas du YAML) : un titre, des ingrédients et une suite d'étapes.
Chaque étape a un texte, et peut avoir une pesée et un réglage machine. On l'écrit avec n'importe quel
éditeur de texte, puis on l'importe sur le robot.

Le plus simple pour commencer : écrire une recette sur le robot (*Recettes › +*), l'exporter
(*Réglages › Recettes › Mes recettes › Exporter* : fichier `Download/toque-mes-recettes.json`), et partir de ce fichier.

## Le fichier

```json
{
  "format": "toque-recettes-1",
  "recipes": [
    { "title": "…", "steps": [ … ] }
  ]
}
```

Le mot `toque-recettes-1` doit être dans le fichier : c'est lui qui le fait reconnaître. Un fichier peut
contenir plusieurs recettes.

## Une recette

| Champ | Obligatoire | Contenu |
|---|---|---|
| `title` | oui | le nom de la recette |
| `id` | non | identifiant ; sans lui, il est tiré du titre. Réimporter le même `id` **met à jour** la recette |
| `category`, `tags` | non | catégorie (texte) et mots-clés (liste de textes) |
| `servings` | non | nombre de personnes |
| `prepMinutes`, `totalMinutes` | non | temps de préparation et temps total, en minutes |
| `difficulty` | non | 1, 2 ou 3 |
| `notes` | non | une note libre |
| `ingredients` | non | des groupes : `{"group": "Pour la pâte", "items": [...]}` ; chaque ingrédient est soit un texte (`"500 g de farine"`), soit `{"qty": "500", "unit": "g", "name": "farine", "note": ""}` |
| `steps` | oui | la liste des étapes, dans l'ordre |

## Une étape

```json
{ "text": "Ajoutez le lait.", "weigh": { "label": "lait", "grams": 1000 } }
{ "text": "Faites chauffer.", "machine": { "program": "manuel", "seconds": 600, "tempC": 80, "speed": 1 } }
```

- `text` : ce qui s'affiche à l'écran.
- `weigh` (facultatif) : la balance s'affiche avec la quantité à atteindre (`grams`) et un bip quand elle est atteinte.
- `machine` (facultatif) : le réglage que le bouton *Lancer* envoie.

| Champ de `machine` | Contenu |
|---|---|
| `program` | `manuel`, `petrir`, `vapeur`, `rissoler`, `turbo` ; sur le Smart seulement : `mixer`, `smoothie`, `sous-vide`, `mijoter`, `fermenter` |
| `seconds` | durée en secondes |
| `tempC` | température en °C (`manuel` et programmes chauffants du Smart) ; 0 : sans chauffe |
| `speed` | vitesse 0 à 10 (`manuel`) |
| `reverse` | `true` : sens inverse (vitesse 3 au plus) |
| `accessory` | `blade` (lame, par défaut) ou `whisk` (fouet, vitesse 4 au plus) |
| `pulses` | `turbo` : nombre d'impulsions conseillées |

Les réglages suivent les règles de l'écran *Cuisson manuelle* de votre robot : seulement ses températures
(37, 45, 50… par pas de 5 sur le Connect ; le Smart a aussi 40 °C), vitesse 3 au plus en chauffant,
de 5 s à 99 min (15 min au plus au-dessus de la vitesse 6).

## Ce qu'il n'y a pas, exprès

Pas de boucle, pas de condition, pas de « tant que » : une recette est une suite d'étapes, et chaque réglage
passe par les mêmes règles de sécurité que sur l'écran du robot avant de partir. Le temps d'une étape compte
**dès le départ, chauffe comprise** : pour « chauffer jusqu'à 75 °C puis garder 5 minutes », faites deux étapes,
la première assez longue pour monter en température. Seule la vapeur attend l'ébullition avant de compter
(*Réglages › Préchauffer avant la cuisson vapeur*).

## Exemple : pasteuriser du lait

```json
{
  "format": "toque-recettes-1",
  "recipes": [
    {
      "id": "lait-pasteurise",
      "title": "Lait pasteurisé",
      "servings": 4,
      "totalMinutes": 20,
      "ingredients": [{ "group": "", "items": ["1 L de lait cru"] }],
      "steps": [
        { "text": "Versez le lait dans le bol.", "weigh": { "label": "lait", "grams": 1030 } },
        { "text": "Chauffez en remuant doucement.", "machine": { "program": "manuel", "seconds": 720, "tempC": 75, "speed": 1 } },
        { "text": "Gardez 5 minutes à 75 °C.", "machine": { "program": "manuel", "seconds": 300, "tempC": 75, "speed": 1 } },
        { "text": "Versez dans des bouteilles propres et refroidissez vite." }
      ]
    }
  ]
}
```

## Mettre le fichier sur le robot

1. Copiez le fichier dans le dossier `Download` du robot, par exemple :
   `adb push lait.json /sdcard/Download/`
2. Sur le robot : *Réglages › Recettes › Mes recettes › Importer*. Tous les fichiers de recettes Toque du dossier
   `Download` sont lus ; une recette déjà là (même `id`) est mise à jour.
3. Les recettes arrivent dans *Mes recettes*. **Chaque réglage machine importé est à vérifier une fois sur
   le robot** avant son premier lancement, quoi que dise le fichier. Un réglage hors des règles est importé,
   mais il faudra l'adapter au moment de cuisiner.

Autres façons d'écrire des recettes : l'éditeur du robot, le Toque Compagnon (téléphone), le site
[toqueapp.org](https://toqueapp.org), ou un serveur [Mealie](MEALIE.md). Pour une appli qui envoie des
recettes par le réseau : l'API du Compagnon (`POST /api/recipes`, voir [COMPANION.md](COMPANION.md)).
