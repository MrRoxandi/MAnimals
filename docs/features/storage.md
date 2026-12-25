# Keeping an animal in an item

`/animals store <animal>` turns one of your loaded animals into a saddle item. The animal leaves the world; the whole
entity, with its genes, needs and owner, is saved in the database table `stored_animals` under a token that the item
carries. Right-click a block with the item to let the animal out next to it; the item is used up.

Wait for confirmation before interacting with the animal again. While the database saves the snapshot,
the animal stays in the world. If your access changes, the animal unloads, or someone changes its cargo,
the command stops without issuing a saddle. Retry once the animal is available and its inventory is stable.

The plugin takes the saddle just before spawning the animal. You can then change slots. If spawning or
confirmation fails, the saddle returns to your inventory or drops at your feet if the inventory is full.
If you are offline or in another region, look at the release spot instead.

The database keeps the snapshot until the animal has spawned and been recognized. An orderly shutdown
clears attempts that have not yet started spawning. If a release is interrupted, keep the item if you
still have it and restore access to the database and original world. The plugin checks the saved entity ID
and release chunk. If it cannot determine whether a spawn succeeded, it retains the snapshot and blocks
another spawn. This also applies to unfinished releases from older versions. An administrator should
check the world and backups before intervening.
Once confirmed, copies of the item no longer work.

Needs the right `manage` on the animal (the owner has it) and the database.
Managers can use the loaded animal's UUID as `<animal>`.
