-- Livret PDF (thème Parchemin) : l'auteur choisit le placement d'une illustration dans la
-- galerie d'un arc, d'un chapitre, d'une scène ou d'une quête (bandeau, pleine page, fondue
-- en bas de page…). Carte JSON « id d'image → placement » ; absente ou vide = règles par défaut.
ALTER TABLE arcs ADD COLUMN illustration_placements TEXT;
ALTER TABLE chapters ADD COLUMN illustration_placements TEXT;
ALTER TABLE scenes ADD COLUMN illustration_placements TEXT;
ALTER TABLE quests ADD COLUMN illustration_placements TEXT;
