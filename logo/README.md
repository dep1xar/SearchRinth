# Логотип SearchRinth

Лупа, в стеклышке — логотип Modrinth (зелёный `#1BD96A`, оригинальные пути
взяты из репозитория `modrinth/code`, не нарисованы вручную).

- `logo.svg` — источник, править здесь
- `preview.png` — просмотр в 256px
- `render.js` — пересборка PNG

Пересобрать после правки SVG:

    npm i @resvg/resvg-js@2.6.2
    node render.js

Скрипт перезаписывает `../src/main/resources/searchrinth_logo.png` (128px) —
именно этот файл Forge показывает в списке модов через `logoFile` в mods.toml.
