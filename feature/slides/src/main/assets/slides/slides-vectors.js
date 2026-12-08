// Extend the bundled layout engine with the newer math and path element types.
// Saved pages with custom fonts use the server preview. The local engine uses built-in faces for those fonts.
// Render via temporary image slots so grouping, layer order and rotation stay with the engine.
var molaSlidesSvgWithVectors = (function () {
    function renderPage(layoutJson, slideJson, hideTextOf) {
        const layout = JSON.parse(layoutJson);
        const slide = JSON.parse(slideJson);
        const slots = [];
        const definitions = [];
        if (hideTextOf) {
            const element = slide.elements.find(item => item.id === hideTextOf);
            if (element?.text) {
                element.text.paragraphs = element.text.paragraphs.map(paragraph => ({ ...paragraph, runs: [] }));
            }
        }
        const customFamilies = new Set((layout.fonts ?? []).map(font => font.family));
        if (customFamilies.size) {
            substituteFonts(layout.theme);
            substituteFonts(slide.elements);
            layoutJson = JSON.stringify(layout);
        }

        function substituteFonts(value) {
            if (!value || typeof value !== "object") return;
            if (customFamilies.has(value.fontLatin)) value.fontLatin = "Inter";
            if (customFamilies.has(value.fontEa)) value.fontEa = "Noto Sans SC";
            for (const child of Object.values(value)) substituteFonts(child);
        }

        function replaceElements(elements) {
            return elements.map(element => {
                if (element.type === "group") {
                    return { ...element, children: replaceElements(element.children) };
                }
                if (element.type !== "math" && element.type !== "path") return element;
                const index = slots.length;
                const content = element.type === "math"
                    ? renderMath(element, layout.theme.textColor)
                    : renderPath(element, index);
                slots.push(content);
                const { id, x, y, w, h, rotation } = element;
                return { id, type: "image", asset: ":mola-vector:" + index, fit: "stretch", x, y, w, h, rotation };
            });
        }

        function renderPath(element, index) {
            const { w, h, viewBox, commands, fill, stroke, shadow } = element;
            const scaleX = w / viewBox.width;
            const scaleY = h / viewBox.height;
            const path = commands.map(command => {
                const { op, x, y, x1, y1, x2, y2 } = command;
                const end = `${round(x * scaleX)} ${round(y * scaleY)}`;
                switch (op) {
                    case "M":
                    case "L": return `${op}${end}`;
                    case "Q": return `Q${round(x1 * scaleX)} ${round(y1 * scaleY)} ${end}`;
                    case "C": return `C${round(x1 * scaleX)} ${round(y1 * scaleY)} ${round(x2 * scaleX)} ${round(y2 * scaleY)} ${end}`;
                    case "Z": return "Z";
                    default: throw new Error("无法识别的路径指令");
                }
            }).join(" ");
            // The rectangle renderer supplies the same fill, stroke and shadow as for other shapes.
            const frame = {
                id: `${slide.id}-native-vector-${index}`,
                background: { type: "solid", color: "#FFFFFF", alpha: 0 },
                elements: [{ id: element.id, type: "shape", geometry: "rect", x: element.x, y: element.y, w, h, fill, stroke, shadow }]
            };
            const rendered = MolaSlidesCore.slideSvg(layoutJson, JSON.stringify(frame));
            const content = rendered.slice(rendered.indexOf(">") + 1, -6)
                .replace(/<defs>([\s\S]*?)<\/defs>/, (_, defs) => { definitions.push(defs); return ""; })
                .replace(/^<rect[^>]*\/>/, "");
            return content.replace(/<path d="[^"]*"/, `<path d="${path}"`);
        }

        slide.elements = replaceElements(slide.elements);
        const svg = MolaSlidesCore.slideSvg(layoutJson, JSON.stringify(slide));
        if (slots.length === 0) return svg;
        return svg.replace(/<image href="asset:%3Amola-vector%3A(\d+)"[^>]*\/>/g, (_, index) => slots[Number(index)])
            .replace(/<defs>/, "<defs>" + definitions.join(""));
    }

    function renderMath(element, textColor) {
        const { svg, viewBox: [x, y, w, h] } = MolaMath.mathToSvg(element.latex, {
            color: element.color ?? textColor,
            display: element.display ?? true
        });
        const scale = Math.min(element.w / w, element.h / h);
        const left = element.x + (element.w - w * scale) / 2 - x * scale;
        const top = element.y + (element.h - h * scale) / 2 - y * scale;
        return `<g transform="translate(${round(left)} ${round(top)}) scale(${scale})">${svg.slice(svg.indexOf(">") + 1, -6)}</g>`;
    }

    function round(value) {
        return Math.round(value * 100) / 100;
    }

    return renderPage;
})();
