FrameFlow optional mpv runtime directory

Do not add an arbitrary mpv.exe to a release build.
Before packaging, this directory must contain the reviewed runtime and its
corresponding license/source notices:

  mpv.exe
  LICENSE.txt
  SOURCE.txt
  MANIFEST.json (review evidence, required checks and SHA256 for every payload file)

SOURCE.txt must identify the exact upstream revision and binary distributor.
The package build copies this directory into the application resources, and
FrameFlow discovers mpv.exe through compose.application.resources.dir.
Windows packaging runs scripts/Test-MpvBundle.ps1 before copying resources.
This gate verifies review records and hashes; it does not perform a legal or security audit.
