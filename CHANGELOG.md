# Changelog

## 1.2.1 - 2026-12-12

### Added

- **New plants:** Oh The Biomes We've Gone (crops, berries, glowcane, cattails, aloe, tree fruit and every sapling) and Nether Descent (berries, sythian stalks, vines, roots, fungi and the arisian sapling).

### Changed

- Nether wart now grows best at 95-175°F (was 105-190), and weeping and twisting vines at 95-150°F (was 120-200). The vines' old band centred on 160°F, hotter than any Nether biome, so they grew slowly in their own forests; and nether wart and the vines withered in soul sand valleys.

### Fixed

- The mods list now shows Crop Climates' real version instead of `0.0NONE`.

## 1.2.0 - 2026-12-08

### Added

- **Reading panel.** Hold a Soil Tester in either hand and look at a crop to see its temperature, the day's temperature range, humidity, sunlight and growth, what it wants instead, and why it is wilting. This replaces the right-click chat report. Each player can move the panel or turn it off in `crop_climates-client.toml`.
- **Hygrometer panel.** Look at a Hygrometer, whatever you're holding, to see the state of its room and what each source does to the humidity. This replaces its chat report too.
- **Leak finding.** A room that isn't sealed now says where the hole is, in chat and on the panel, and puffs particles there. Right-click the Hygrometer to see the puff again.
- **Named greenhouses.** Use a name tag on a Hygrometer to name its greenhouse. The Hygrometer keeps its name when broken; craft it by itself to clear the name.
- **Greenhouse tooltips.** Hold Alt over blocks and buckets that change a greenhouse's humidity to see what they do.
- **Three advancements:** Climate control, Hothouse flower, and Call me by your name.
- **New plants:** BetterEnd, BetterNether, Meadow and Mystic's Biomes, plus the Ecologics maple sapling.
- **Overweight Farming support.** Crops only turn into giants when they're thriving (`overweightMinGrowth`), and the straw hat's growth boost follows the climate.
- **Macaw's Roofs support.** Closed attic roofs seal greenhouses and hold Cold Sweat hearth air; open ones leak. Add other openable panels with the `crop_climates:seals_when_closed` block tag.

### Changed

- **Bone meal follows the climate.** On a plant growing below 1×, it works only as often as the growth multiplier, and a failed use is still spent. Set `bonemealFollowsClimate` to `false` for vanilla bone meal.
- Seed and sapling tooltips now say what is wrong where you're standing, and list sunlight needs.
- The Hygrometer's status light is bigger and brighter, and blinks when its room is too small or too large.
- Shift-right-clicking a Hygrometer to rescan always tells you the result.
- Jade says why a Hygrometer's room isn't a greenhouse.
- The existing advancements are reordered and explain more, and copper or seeds unlock the Soil Tester and Hygrometer recipes in the recipe book.
- Taking a mob's temperature with the Soil Tester has a short cooldown.
- `/cropclimates audit` skips plants that never grow on their own.

### Fixed

- Sealing a room some time after hanging its Hygrometer now grants the greenhouse advancement.
- Bonus growth no longer overwrites a plant that another mod just replaced.
- Soil Tester readings on solid ground now account for sunlight and rain.
- Players and named mobs are no longer called "The" when you take their temperature.
