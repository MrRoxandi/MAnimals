# Keeping an animal in an item

`/animals store <animal>` turns one of your loaded animals into a saddle item. The animal leaves the world; the whole
entity, with its genes, needs and owner, is saved in the database table `stored_animals` under a token that the item
carries. Right-click a block with the item to let the animal out next to it; the item is used up.

The database keeps the snapshot until the animal has spawned and been recognized. If a release is interrupted,
use the item again after the database and original world are available. The plugin checks the saved entity ID
and release chunk before retrying. Once confirmed, copies of the item no longer work.

Needs the right `manage` on the animal (the owner has it) and the database. The item is a saddle.
