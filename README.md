# Wet Hands (working title) — app control test

Proof that a hand in front of the phone's front camera can operate OTHER apps:
a dot follows the index fingertip over every app, and holding the victory sign taps where the dot is.
Hand tracking is MediaPipe Hands, on the phone, offline (model and finger test copied from Finger Paint Lab; theirs unchanged).

How: an accessibility service (turned on once in Settings > Accessibility > Wet Hands) draws the dot
and sends real taps; it is started from the app's own screen so Android lets it keep the camera.
Logs: `adb logcat -s WetHands` (every tap, with the app it landed in).

Build: GitHub Actions (`wethands-apk` artifact). Local Android builds don't fit this machine.
Signing: test-only key in the repo so updates install over each other. Not a release key.
