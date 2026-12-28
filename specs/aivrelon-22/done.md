# aivrelon-22: what was done

- The Voice button exists on Windows and Linux. Java records the microphone, whisper.cpp on the same computer writes the words. Sound is not sent anywhere and is removed after recognition.
- At the first press aivrelon shows what it will download, how much it weighs and from where, and waits for "yes". The `large-v3-turbo` model (574 MB, huggingface.co); on Windows also whisper.cpp (9 MB, github.com). Files are verified by checksum. On Arch the program is installed by `sudo pacman -S --needed whisper-cpp` in a terminal.
- Mac stays on Apple's recognition.

Difference from Mac: the text appears all at once after "Stop recording", not during speech. Without a fast graphics card this may take noticeable time.
Checked: on a Mac the same code with speech recordings in Russian, English and mixed; on Windows and Linux servers with a synthetic voice (see the Voice check). Recording from a real microphone and the button on a Windows and Linux screen were not checked.
