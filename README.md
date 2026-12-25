# aivrelon для Linux

Редактор кода и IDE. Эта версия — для Arch и систем на его основе (Manjaro, EndeavourOS, CachyOS). Для остальных Linux есть архив.

## Установка на Arch

Скачайте файл `aivrelon-<версия>-x86_64.pkg.tar.zst` со страницы Releases и выполните в папке с ним:

```bash
sudo pacman -U aivrelon-*.pkg.tar.zst
```

Программа появится в меню приложений, команда — `aivrelon`. Своя Java внутри. Удаление: `sudo pacman -R aivrelon`. Настройки остаются.

## Другие Linux

Распакуйте `aivrelon-<версия>-linux-x86_64.tar.gz` и запустите `aivrelon/bin/aivrelon`.

## Что знать заранее

- На Wayland программа работает через XWayland (пакет `xorg-xwayland`). При масштабе 125% или 150% текст может быть размытым.
- Чтобы вход в GitHub запоминался: `git config --global credential.helper /usr/lib/git-core/git-credential-libsecret`.
- Голосового ввода и центра загрузок здесь нет: программы на Arch ставит `pacman`.

## Сборка из исходников

Нужны JDK 25 (`JAVA_HOME`) и [scala-cli](https://scala-cli.virtuslab.org/install).

```bash
./build-linux.sh
```

```bash
./run.sh
```
