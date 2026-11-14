"""Adapter d'extraction de texte PDF — implémente le port PdfTextExtractor.

Stratégie HYBRIDE auto :
  1. On tente d'abord l'extraction de la couche texte (PyMuPDF). Les PDF
     "born-digital" (livres de règles officiels type Nimble, faits dans
     InDesign/Affinity : très graphiques mais avec une vraie couche texte)
     passent par là → rapide, fidèle, AUCUN OCR.
  2. Si une page ne rend (quasi) aucun texte → c'est probablement une image
     (scan ou page 100% illustrée). On rasterise la page et on la passe à
     Tesseract (OCR). Gère donc aussi les scans purs et les PDF mixtes.

Tesseract est un binaire SYSTÈME (installé dans l'image Docker du Brain). S'il
est absent (ex: exécution locale Windows sans install), l'OCR est désactivé
proprement : les pages-images ressortent vides mais l'extraction ne plante pas,
et le diagnostic le signale (used_ocr reste False, texte vide).
"""
from __future__ import annotations

import logging
import re

import pymupdf as fitz  # PyMuPDF — on importe par le nom canonique `pymupdf`
# (et NON `import fitz`) pour éviter la collision avec le faux paquet PyPI "fitz"
# qui échoue sur `from frontend import *`.

from app.domain.models import ExtractedDocument, ExtractedPage, TextLine, TocEntry
from app.domain.ports import PdfExtractionError
from app.infrastructure.pdf_layout import CELL_SEPARATOR, LayoutBlock, LayoutLine, place_lines, split_cells

logger = logging.getLogger(__name__)

# En dessous de ce nombre de caractères "significatifs" sur une page, on
# considère qu'il n'y a pas de couche texte exploitable → repli OCR.
_MIN_TEXT_CHARS = 20

# DPI de rasterisation avant OCR. 300 = bon compromis qualité/vitesse pour du
# texte de livre. Plus haut = plus lent et plus gourmand en mémoire.
_OCR_DPI = 300

# Langues Tesseract : français + anglais (la plupart des règles de JDR FR ont
# des termes anglais résiduels). Doivent être installées dans l'image Docker
# (tesseract-ocr-fra, tesseract-ocr-eng).
_OCR_LANGS = "fra+eng"


# Caractères de contrôle laissés par certaines mises en page (tabulations, retours arrière…).
_CONTROL_CHARS = re.compile(r"[\x00-\x1f\x7f]+")


def _clean(text: str) -> str:
    """Texte d'une ligne sans caractères de contrôle ni espaces en trop."""
    return " ".join(_CONTROL_CHARS.sub(" ", text).split())


class PyMuPdfTextExtractor:
    """Extracteur PDF basé sur PyMuPDF, avec repli OCR Tesseract optionnel."""

    def __init__(self) -> None:
        # On détecte la disponibilité de l'OCR une seule fois (le binaire
        # Tesseract ne va pas apparaître/disparaître en cours d'exécution).
        self._ocr_available = self._detect_ocr()

    @staticmethod
    def _detect_ocr() -> bool:
        """True si pytesseract + le binaire Tesseract sont disponibles."""
        try:
            import pytesseract

            pytesseract.get_tesseract_version()
            return True
        except Exception as exc:  # ImportError, TesseractNotFoundError, etc.
            logger.warning(
                "OCR indisponible (Tesseract non installé ?) : %s. "
                "Les pages sans couche texte ressortiront vides.",
                exc,
            )
            return False

    def extract(self, pdf_bytes: bytes) -> ExtractedDocument:
        try:
            doc = fitz.open(stream=pdf_bytes, filetype="pdf")
        except Exception as exc:
            raise PdfExtractionError(f"PDF illisible ou corrompu : {exc}") from exc

        pages: list[ExtractedPage] = []
        toc: list[TocEntry] = []
        lines: list[TextLine] = []
        try:
            # Bookmarks/outline du PDF : structure officielle du livre, gratuite
            # (pas d'appel LLM). Sert de squelette de référence aux imports.
            try:
                for level, title, page_no in doc.get_toc(simple=True) or []:
                    title = str(title or "").strip()
                    if title:
                        toc.append(TocEntry(level=int(level), title=title, page=int(page_no)))
            except Exception as exc:  # noqa: BLE001 — TOC best-effort, jamais bloquante
                logger.warning("Lecture de la table des matières impossible : %s", exc)

            for index, page in enumerate(doc):
                text = (page.get_text() or "").strip()
                used_ocr = False
                if len(text) < _MIN_TEXT_CHARS and self._ocr_available:
                    ocr_text = self._ocr_page(page)
                    if ocr_text.strip():
                        text = ocr_text.strip()
                        used_ocr = True
                pages.append(ExtractedPage(index=index, text=text, used_ocr=used_ocr))
                lines.extend(self._ocr_lines(index, text) if used_ocr else self._page_lines(index, page))
        finally:
            doc.close()

        return ExtractedDocument(pages=pages, toc=toc, lines=lines)

    @staticmethod
    def _page_lines(index: int, page: "fitz.Page") -> list[TextLine]:
        """Lignes d'une page à couche texte, avec leur taille de caractères dominante.

        Best-effort : une page dont la mise en page ne se lit pas ne rend aucune ligne,
        sans faire échouer l'extraction."""
        out: list[TextLine] = []
        try:
            blocks = page.get_text("dict").get("blocks", [])
        except Exception as exc:  # noqa: BLE001
            logger.warning("Lecture de la mise en page impossible (page %s) : %s", index + 1, exc)
            return out
        layout: list[LayoutBlock] = []
        for block in blocks:
            lines: list[LayoutLine] = []
            for line in block.get("lines", []):
                spans = [s for s in line.get("spans", []) if _clean(str(s.get("text", "")))]
                if not spans:
                    continue
                dominant = max(spans, key=lambda s: len(s["text"]))
                # Arrondi au demi-point : deux lignes d'un même style ont la même taille.
                size = round(float(dominant.get("size", 0)) * 2) / 2
                x0, y0, x1, y1 = line.get("bbox", block.get("bbox", (0, 0, 0, 0)))
                # Un grand blanc dans la ligne sépare deux cellules d'un tableau.
                cells = split_cells(
                    [(s["bbox"][0], s["bbox"][2], _CONTROL_CHARS.sub(" ", str(s.get("text", ""))).replace("|", "/"))
                     for s in line["spans"] if "bbox" in s], size)
                if not cells:
                    continue
                lines.append(LayoutLine(x0, y0, x1, y1, CELL_SEPARATOR.join(cells), size, len(cells)))
            if lines:
                bx0, by0, bx1, by1 = block.get("bbox", (0, 0, 0, 0))
                layout.append(LayoutBlock(bx0, by0, bx1, by1, lines))
        # Ordre de lecture par colonnes et rangées de tableau réunies : cf. pdf_layout.
        for placed in place_lines(layout, float(page.rect.width), float(page.rect.height)):
            out.append(TextLine(index, placed.block, placed.text, placed.size, placed.edge, placed.cells))
        return out

    @staticmethod
    def _ocr_lines(index: int, text: str) -> list[TextLine]:
        """Lignes d'une page passée à l'OCR : taille inconnue (0), un bloc par paragraphe."""
        out: list[TextLine] = []
        block_no = 0
        for raw in text.split("\n"):
            if not raw.strip():
                block_no += 1
                continue
            out.append(TextLine(index, block_no, raw.strip(), 0.0))
        return out

    @staticmethod
    def _ocr_page(page: "fitz.Page") -> str:
        """Rasterise une page et lui applique l'OCR Tesseract."""
        import pytesseract
        from PIL import Image

        pix = page.get_pixmap(dpi=_OCR_DPI)
        img = Image.frombytes("RGB", (pix.width, pix.height), pix.samples)
        try:
            return pytesseract.image_to_string(img, lang=_OCR_LANGS)
        except Exception as exc:
            logger.warning("Échec OCR sur la page %s : %s", page.number, exc)
            return ""
