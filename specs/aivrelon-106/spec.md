# aivrelon-106: permissions of the voice input build

CodeQL (alerts 1 and 2): `.github/workflows/voice.yml` does not state the permissions of `GITHUB_TOKEN`. The build needs only reading.
