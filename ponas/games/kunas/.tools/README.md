# Where the body comes from

All pictures are renders of **BodyParts3D** (© The Database Center for Life Science, CC BY 4.0,
https://dbarchive.biosciencedbc.jp/en/bodyparts3d/), a 3D body made from MRI scans. Every organ keeps
its real place and size; nothing is drawn by hand or moved. Release 4.0, except lungs, face and front
belly muscles (release 3.0, same coordinates; 4.0 has no lung surface). Coordinates in `geo.js` are mm.

To render again: unzip `isa_BP3D_4.0_obj_99.zip`, `partof_BP3D_4.0_obj_99.zip` and
`BodyParts3D_3.0_obj_99.zip` into `isa/`, `po/`, `v3/`, then `conv.py`, `v3b.py`, `t3.js 0|1|2`,
`pack.py <game dir>`. `parts.json` (which mesh files make each part) and `tags.json` are kept here.
After changing voice.json also run `make-texts.py <game dir>` (on-screen text).
Voice: `make-voice.py <game dir>` (Ona; lines with @ are the patient, Leonas).
