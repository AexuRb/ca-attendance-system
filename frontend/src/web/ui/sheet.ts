import { strToU8, strFromU8, zipSync, unzipSync } from "fflate";
import { requireThat } from "./work";
export type Cell = string | number | null | undefined;
export function download(name: string, blob: Blob) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = name;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 30000);
}
function column(i: number): string {
  return (i >= 26 ? column(Math.floor(i / 26) - 1) : "") + String.fromCharCode(65 + (i % 26));
}
function escape(value: Cell) {
  return String(value ?? "")
    .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/g, "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}
export function workbook(rows: Cell[][]) {
  const root = "http://schemas.openxmlformats.org/";
  const xmlns = root + "spreadsheetml/2006/main";
  const rel = root + "officeDocument/2006/relationships";
  const relationship = (type: string, path: string) =>
    strToU8(
      '<Relationships xmlns="' +
        root +
        'package/2006/relationships"><Relationship Id="rId1" Type="' +
        rel +
        "/" +
        type +
        '" Target="' +
        path +
        '"/></Relationships>',
    );
  const sheet = rows
    .map(
      (row, i) =>
        '<row r="' +
        (i + 1) +
        '">' +
        row
          .map(
            (value, j) =>
              '<c r="' +
              column(j) +
              (i + 1) +
              '" ' +
              (typeof value === "number"
                ? 't="n"><v>' + value + "</v>"
                : 't="inlineStr"><is><t xml:space="preserve">' + escape(value) + "</t></is>") +
              "</c>",
          )
          .join("") +
        "</row>",
    )
    .join("");
  const zip = zipSync({
    "[Content_Types].xml": strToU8(
      '<Types xmlns="' +
        root +
        'package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
    ),
    "_rels/.rels": relationship("officeDocument", "xl/workbook.xml"),
    "xl/workbook.xml": strToU8(
      '<workbook xmlns="' +
        xmlns +
        '" xmlns:r="' +
        rel +
        '"><sheets><sheet name="数据" sheetId="1" r:id="rId1"/></sheets></workbook>',
    ),
    "xl/_rels/workbook.xml.rels": relationship("worksheet", "worksheets/sheet1.xml"),
    "xl/worksheets/sheet1.xml": strToU8(
      '<worksheet xmlns="' +
        xmlns +
        '"><cols><col min="1" max="' +
        Math.max(1, rows[0]?.length || 1) +
        '" width="22" customWidth="1"/></cols><sheetData>' +
        sheet +
        "</sheetData></worksheet>",
    ),
  });
  return new Blob([new Uint8Array(zip)], {
    type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  });
}
export function excel(name: string, rows: Cell[][]) {
  download(name + ".xlsx", workbook(rows));
}
export async function readTable(file: File, limit = 1000) {
  requireThat(/\.xlsx$/i.test(file.name) && file.size <= 5242880, "请使用 5 MB 以内的 .xlsx 文件。");
  let bytes = 0;
  const files = unzipSync(new Uint8Array(await file.arrayBuffer()), {
    filter: (f) => {
      if (!/^xl\/(sharedStrings|worksheets\/sheet1|workbook)\.xml$/.test(f.name)) return false;
      bytes += f.originalSize;
      requireThat(bytes < 16000000, "展开后的文件过大，请分批导入。");
      return true;
    },
  });
  function parse(path: string) {
    const raw = files["xl/" + path + ".xml"];
    requireThat(raw, "未找到工作表，请使用下载的模板。");
    const text = strFromU8(raw);
    requireThat(!/<!DOCTYPE/i.test(text), "工作表格式不支持。");
    const xml = new DOMParser().parseFromString(text, "application/xml");
    requireThat(!xml.querySelector("parsererror,f"), "文件解析失败或含公式，请粘贴为值后再导入。");
    return xml;
  }
  const strings = files["xl/sharedStrings.xml"]
    ? [...parse("sharedStrings").querySelectorAll("si")].map((s) => s.textContent ?? "")
    : [];
  const rows: string[][] = [];
  for (const row of parse("worksheets/sheet1").querySelectorAll("sheetData row")) {
    const i = Number(row.getAttribute("r")) || rows.length + 1;
    requireThat(
      i > 0 && i <= limit + 1 && Number.isInteger(i) && !rows[i - 1],
      "请检查行号，单次最多 " + limit + " 行。",
    );
    const cells: string[] = [];
    for (const c of row.querySelectorAll("c")) {
      const key = c.getAttribute("r")?.match(/^[A-Z]+/)?.[0];
      const j = key ? [...key].reduce((s, v) => s * 26 + v.charCodeAt(0) - 64, 0) - 1 : cells.length;
      requireThat(j < 100, "列数超过限制。");
      const value = c.querySelector("v")?.textContent ?? c.querySelector("is")?.textContent ?? "";
      cells[j] = (c.getAttribute("t") === "s" ? strings[+value] || "" : value).trim();
    }
    rows[i - 1] = cells;
  }
  return rows;
}
