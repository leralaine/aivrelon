# aivrelon-19: what was done

- Mac and Linux: `./setup.sh`. Windows: `setup.cmd`.
- If there is no JDK 25 or Scala CLI, they are downloaded into the `.tools` folder of the repository and verified by checksum. Nothing is installed into the system.
- A Mac also needs Apple's tools (the script opens their installation itself), Linux a screen or `xorg-server-xvfb`.

On a Mac only the path where everything is already there was checked. Downloading is checked by the `setup` jobs on Windows and Linux in GitHub.
