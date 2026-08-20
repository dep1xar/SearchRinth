// Рендер логотипа: logo.svg -> PNG для mods.toml (logoFile).
// Запуск:  npm i @resvg/resvg-js@2.6.2   &&   node render.js
// Пишет searchrinth_logo.png (128px, его подхватывает Forge) и preview.png (256px).
const { Resvg } = require('@resvg/resvg-js');
const fs = require('fs');
const path = require('path');

const here = __dirname;
const svg = fs.readFileSync(path.join(here, 'logo.svg'), 'utf8');

function render(size, outPath) {
    const png = new Resvg(svg, {
        fitTo: { mode: 'width', value: size },
        background: 'rgba(0,0,0,0)',
    }).render().asPng();
    fs.writeFileSync(outPath, png);
    console.log(`${path.basename(outPath)}: ${size}px, ${png.length} bytes`);
}

// 128px идёт прямо в ресурсы мода — именно этот файл читает Forge.
render(128, path.join(here, '..', 'src', 'main', 'resources', 'searchrinth_logo.png'));
// 256px просто для просмотра.
render(256, path.join(here, 'preview.png'));
