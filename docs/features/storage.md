# Keeping an animal in an item

`/animals store <animal>` turns one of your loaded animals into a saddle item. The animal leaves the world; the whole
entity, with its genes, needs and owner, is saved in the database table `stored_animals` under a token that the item
carries. Right-click a block with the item to let the animal out next to it; the item is used up.

An animal can be let out only once. A copy of the item, a second copy used at the same moment and a server restart
in between never give a second animal: the row is removed in the one database writer, and the first caller gets it.
If the server refuses the spawn, the row is put back and the item keeps working.

Needs the right `manage` on the animal (the owner has it) and the database. The item is a saddle.
