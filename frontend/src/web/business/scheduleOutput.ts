import type { Sheet } from "./reports";
import { download } from "../ui/sheet";
export function scheduleOutput(sheet: Sheet, print: boolean) {
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d")!;
  const width = Math.max(1000, 210 * sheet.headers.length);
  const col = (width - 80) / sheet.headers.length;
  const font = "system-ui, sans-serif";
  ctx.font = "18px " + font;
  function wrap(text: string) {
    return text.split("\n").flatMap((line) => {
      const parts: string[] = [];
      let current = "";
      for (const ch of line) {
        if (ctx.measureText(current + ch).width > col - 20) {
          parts.push(current);
          current = "";
        }
        current += ch;
      }
      return [...parts, current];
    });
  }
  const grid = [sheet.headers, ...sheet.rows].map((row) => row.map((cell) => wrap(String(cell ?? ""))));
  const heights = grid.map((row) => Math.max(70, Math.max(...row.map((cell) => cell.length)) * 27 + 22));
  const height = heights.reduce((a, b) => a + b, 148);
  const scale = Math.min(2, 15000 / height, 15000 / width);
  canvas.width = width * scale;
  canvas.height = height * scale;
  ctx.scale(scale, scale);
  ctx.fillStyle = "white";
  ctx.fillRect(0, 0, width, height);
  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  ctx.font = "600 30px " + font;
  ctx.fillStyle = "#182f4a";
  ctx.fillText("计算机协会值班安排表", width / 2, 58);
  let y = 108;
  grid.forEach((row, i) => {
    const h = heights[i]!;
    row.forEach((parts, j) => {
      const x = 40 + col * j;
      ctx.fillStyle = !i ? "#e2eeff" : !j ? "#f2f6fb" : "#fff";
      ctx.fillRect(x, y, col, h);
      ctx.strokeStyle = "#c7d5e5";
      ctx.strokeRect(x, y, col, h);
      ctx.font = (!i || !j ? "600 " : "") + "18px " + font;
      ctx.fillStyle = "#192e49";
      parts.forEach((part, n) => ctx.fillText(part, x + col / 2, y + h / 2 + (n - (parts.length - 1) / 2) * 27));
    });
    y += h;
  });
  if (!print) {
    canvas.toBlob((blob) => {
      if (blob) download("计算机协会_整周排班表.png", blob);
    });
    return;
  }
  const frame = document.createElement("iframe");
  frame.style.cssText = "position:fixed;width:0;height:0;border:0";
  document.body.append(frame);
  const doc = frame.contentDocument!;
  const style = doc.createElement("style");
  style.textContent =
    "@page{size:A4 landscape;margin:10mm}body{margin:0}img{width:100%;height:185mm;object-fit:contain}";
  doc.head.append(style);
  const image = doc.createElement("img");
  image.onload = () => {
    frame.contentWindow!.addEventListener("afterprint", () => setTimeout(() => frame.remove(), 0));
    frame.contentWindow!.print();
  };
  doc.body.append(image);
  image.src = canvas.toDataURL();
}
