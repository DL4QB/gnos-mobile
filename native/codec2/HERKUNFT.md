# Codec2 (FreeDV-Sprachcodec) in gnos mobile

Quelle: https://github.com/drowe67/codec2, Commit e39d3f9 (Version 2.0.0).
Lizenz: GNU Lesser General Public License 2.1 (siehe COPYING).

Verwendet werden nur die Teile fuer die Codec2-Sprachmodi 2400 und 1600
(Erzeugung/Decodierung von 8-kHz-Mono-PCM). Die Dateien codebook.c und
codebookge.c sind mit dem Codec2-Werkzeug generate_codebook aus den
mitgelieferten Codebook-Textdateien erzeugt und liegen daher fertig bei.
Die Anpassungen beschraenken sich auf die Build-Einbindung (CMake) und
die JNI-Bruecke; der Codec2-Code selbst ist unveraendert.
