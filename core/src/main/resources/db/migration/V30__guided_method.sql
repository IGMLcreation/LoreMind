-- Méthodes guidées (mentor) : le chapitre garde la méthode qu'il suit (« five-room »,
-- « investigation »…) et chaque scène le rôle qu'elle y tient (« room3 », « conclusion »…).
-- Sans cela, la méthode disparaissait dès la création du squelette.
ALTER TABLE chapters ADD COLUMN guided_method VARCHAR(64);
ALTER TABLE scenes ADD COLUMN guided_role VARCHAR(64);
