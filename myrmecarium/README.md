# Myrmecarium

A pixel-art ant colony god sandbox in a glass terrarium, running from a single HTML file.

- `index.html` — the whole game: embedded CSS, vanilla JavaScript, HTML5 Canvas, an
  embedded pixel font, procedural art and sound-free feedback. No network access, no
  dependencies. Open it in any mobile or desktop browser.
- `android/` — a thin Android WebView wrapper (Java, no libraries) that ships the file
  as `assets/index.html`.
- `tools/` — headless checks (jsdom + a real 2D canvas) and the launcher icon generator.

## Playing

| Tool | What it does |
|---|---|
| PAN | One finger drags the camera, two fingers pinch-zoom (always). |
| DIG / FILL | Tap or drag to tunnel through earth, or build it back up with dirt, stone, sand or clay. |
| SPAWN | Workers, soldiers, a queen; berries, seeds, sugar crumbs, dead beetles, leaves; all thirteen kinds of animal; spiders, a rival colony, a flood, toxin. |
| ORDER | Drop a *Dig here*, *Gather here* or *Attack here* pheromone beacon. |
| POWER | Twenty god powers: lightning, meteor, earthquake, tornado, storm, wind, fire, lava, volcano, freeze, a local rain cloud, a rain of food, planting a tree / bush / flower, cloning ants, a giant ant, healing, erasing, and day / night. |
| WORLD | Rain / sunny / cloudy / auto weather, time of day, 1x / 2x / 5x speed, random events on / off, the heat lamp, the lid vent, clear or regenerate the world. |
| INSP | Tap an ant to track its role, task, cargo, needs, mood and health, or an animal or a spider to see what it is doing and how it feels; follow it with the camera. |

Rain is physical: every drop falls from the sky and stops at the first solid tile in its
column. A roof, an overhang or a mound therefore keeps everything under it dry — build a
house and the inside stays dry while it pours outside; punch a hole in the roof and the
rain comes in through that one column. Water pools into puddles, runs off edges, soaks
into soil and puts out fire; lava melts its way down, burns what it touches and turns to
stone when it meets water. Fire burns plants and the grass around them, then dies out.
Wind slants the rain, pushes loose food and ants along the surface and fans flames.

Freeze turns standing water into solid ice that ants can walk across (and that lightning
shatters, lava melts or a warm sun thaws). An earthquake crumbles exposed soil and sand,
drops mounds, sloshes pools and hurts ants. A tornado wanders for a few seconds and throws
ants, spiders and food about. A storm is heavy rain with wind and lightning. A volcano
raises a cone with a lava-filled vent that throws lava bombs for a few seconds. A tap of
WIND blows to the right; drag it to blow in the direction of the drag.

The world also brings its own surprises every 45–90 seconds while **WORLD › EVENTS** is
on: storms, heat waves, earthquakes, meteor showers, a food bloom, spiders, a raid by the
rival colony, a flood wave, frost and gales. A banner names each one as it starts.

## The terrarium

The colony lives in a glass tank on a plinth: glass walls with reflections, a lid with
vent slats, a heat lamp over it and two dial gauges. The tank has a climate of its own —
temperature and humidity drift with the weather, the time of day and the lamp, and the
glass fogs up when it gets humid. **WORLD › LAMP** warms the tank and keeps the colony
awake after dark; **WORLD › VENT** opens the lid so that ladybugs, butterflies, bees and
flies can fly in. Warmth makes surface activity a little faster, cold slows it down. The
HUD chip shows the climate and what the colony is busy with right now.

## The other animals

Thirteen kinds of animal share the tank from the start: aphids, ladybugs, caterpillars
(which spin a cocoon and come out as butterflies), butterflies, bees, flies, fireflies
(at night), snails, grasshoppers, stag beetles, woodlice, centipedes and frogs. They are
part of the simulation, not decoration: they move, eat, hide, sleep, get eaten and grow
old. Ladybugs hunt aphids, caterpillars strip bushes, woodlice clear away dead leaves,
frogs and centipedes hunt ants, and a frog leaves after four catches. They come and go
on their own, and the **SPAWN** tool can place any of them.

## What every creature needs

Every animal, and the spiders too, has a body and a mood of its own. It gets hungry and
thirsty at its own pace, needs sleep (by day or by night, according to its kind), and is
stressed by fear, pain and discomfort. Each kind has its own idea of company: a bee
wants a crowd, a snail is content alone and stressed when crowded. Hunger, thirst,
loneliness, exhaustion or discomfort that lasts too long turns into depression, and an
animal that has given up stops moving and dies. A need that is never met kills in its
own way, and every animal dies of old age when its life runs out. The **INSP** tool
shows all of it: what it wants right now, how it feels, and its age as a share of its
lifespan.

Ants have nerves too. A fight, a flood or a fire stresses them, and an ant cut off from
its sisters gets lonely; stress that lasts turns into depression, which makes an ant
sluggish and slow to start anything. The colony as a whole never stops working because
of it.

## What the ants do

Ants are not just busy, they have reasons. A hungry worker walks to a storeroom that has
food and eats a bite out of a stored item; a tired one finds a quiet corner and sleeps
(most of the colony turns in at night unless the lamp is on); a sentry that spots a
caterpillar drops its post and hunts it; and spare time goes into scouting, grooming,
tending the queen, nursing the brood and antennae-talk with nestmates.

The eye button toggles the pheromone overlay, the pause button stops time, `?` reopens
the help card. On a keyboard: `1`–`8` pick tools, `Space` pauses, `P` toggles the overlay.
`?seed=12345` in the URL makes the world, the weather, the events and every ant decision
reproducible.

## How the colony really lives

Underneath the digging and the foraging, the colony runs on two dozen behaviours taken
from real ants. Each one is a rule of the simulation, not a script.

**Work and food**

- *Jobs by age* — young workers stay in as nurses, middle-aged ones dig and build, old
  ones forage; the inspector names the job by age.
- *Trophallaxis* — a fed worker shares its crop with a hungry nestmate, mouth to mouth.
- *Trophic eggs* — when the storeroom is empty, a worker lays an egg and feeds it to the
  queen.
- *Fungus garden* — foragers carry leaves into the garden, the leaf fragments turn into
  fungus, and hungry workers eat from the garden.
- *Honeypots* — a well-fed worker hangs from the ceiling of the honey chamber with its
  crop swollen with nectar; others drink from it when the storeroom is empty.
- *Seed planting* — the elaiosome is eaten in the granary, the seed is carried out to the
  midden, and it sprouts there: the colony plants its own plants.
- *Tandem running* — a forager that knows where the food is leads a nestmate there, and
  the follower learns the place for next time.
- *Negative pheromone* — a forager that finds nothing where it fed last time marks the
  trail as empty and forgets the place.
- *Leaf litter and nectar* — bushes drop leaves (food for the fungus garden) and
  extrafloral nectar (carried to the honeypots).

**The nest**

- *Ventilation* — stale air makes the colony dig a chimney; when the air is fresh again a
  worker plugs the shaft.
- *Cooling* — in a hot nest workers carry water in and let it evaporate.
- *Brood sorting* — eggs, larvae and pupae are kept in separate piles in the nursery.
- *Basking* — on a mild sunny day pupae are carried out into the sun, where they develop
  faster.
- *Seasons* — in winter the colony gathers in a cluster, the queen stops laying and the
  entrance is plugged with soil; spring and the heat lamp wake it up again.
- *Flood rescue* — flooded brood is carried up to dry ground, and so is the queen.
- *Mould* — a crowded, damp midden grows mould.
- *The heat lamp* — **WORLD › LAMP** warms the tank and keeps the colony awake after dark.

**Defence and neighbours**

- *Territory* — soldiers walk the border of the territory and mark it with the colony's
  odour; the territory grows with the colony.
- *Formic acid* — a soldier sprays its target and whatever stands beside it.
- *Raids and slaves* — a strong colony raids the rival nest, carries off its pupae, and
  they hatch in the raiders' nest as slave workers.
- *Rival housekeeping* — the rival colony keeps house like any other: it forages, feeds
  its queen and raises its brood.

**The colony's life**

- *A queenless colony* — workers lay eggs, and other workers find those eggs and eat them.
- *The nuptial flight* — winged princes and princesses wait for a warm, humid day and
  leave when the lid vent is open; a mated princess digs a chamber and starts a colony of
  her own, a princess that lands in a queenless nest takes the throne, and the males
  leave the tank for good.
- *Death outside* — an ant at the end of its life walks out of the nest and dies outside;
  the body is left where it fell.

## Building the APK

```bash
cd android
gradle :app:assembleRelease        # needs JDK 17 and an Android SDK with platform 35
```

The APK lands in `android/app/build/outputs/apk/release/`. It is signed with the Android
debug key so it can be installed directly.

## Checks

```bash
cd tools
npm install
npm test        # all eleven suites, about a minute
```

| Suite | What it covers |
|---|---|
| `check` | the file is self-contained: one inline script, no remote references, no network calls; every name the script uses is declared |
| `smoke` | boots, renders, runs 600 ticks, every ant on walkable ground |
| `touch` | toolbar, options, pan / pinch, dig brush, inspector |
| `god-tools` | dig / fill brushes, spawning, beacons, weather, speed, clear / regenerate |
| `roof` | physical rain: a roof keeps the inside dry, a hole lets the rain in |
| `powers` | all twenty god powers, replayed identically from the same seed |
| `events` | all ten random events, the EVENTS switch, replay |
| `fauna` | the thirteen animals and the spider: movement, food chain, herding, hunting, metamorphosis, needs, old age, balance over a day |
| `life` | hunger, sleep, spare-time activities, what the colony is focused on |
| `mechanics` | the two dozen real-life behaviours above, each one triggered and measured |
| `soak` | 36,000 ticks: no errors, the colony feeds itself and grows, the nest expands, identical replay |

`node soak.mjs <seed>` runs the soak on another world (`?seed=<n>` in the game does the
same for a player).

The game script is strict, so a browser refuses to run an assignment to a variable that
was never declared, and the game would then stay on `GENERATING WORLD...`. jsdom lets
that slip through, so two guards catch it: `check` reads the script and lists every name
that is not declared, and every suite fails when the script has added a global variable.

## Credits

Font: Silkscreen, © 2001 The Silkscreen Project Authors, SIL Open Font License 1.1
(embedded as a subset). All other art is generated by the game itself.
