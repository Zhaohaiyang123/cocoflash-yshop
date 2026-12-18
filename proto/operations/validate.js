// Local design aid only. It checks a deliberately limited set of formats;
// real uploads require independent server-side security and format validation.
function hasBytes(bytes, offset, expected) {
  return expected.every((value, index) => bytes[offset + index] === value);
}
function inspectPngStructure(bytes) {
  if (!hasBytes(bytes, 0, [137, 80, 78, 71, 13, 10, 26, 10])) return false;
  let offset = 8;
  let header = false;
  let imageData = false;
  while (offset + 12 <= bytes.length) {
    const length = new DataView(
      bytes.buffer,
      bytes.byteOffset + offset,
      4,
    ).getUint32(0);
    const end = offset + 12 + length;
    if (end > bytes.length) return false;
    const name = String.fromCharCode(...bytes.subarray(offset + 4, offset + 8));
    if (!header) {
      if (name !== "IHDR" || length !== 13) return false;
      header = true;
    }
    if (name === "IDAT") imageData = true;
    if (name === "IEND")
      return length === 0 && imageData && end === bytes.length;
    offset = end;
  }
  return false;
}
async function validateImage(bytes, type) {
  const signature =
    type === "image/png"
      ? inspectPngStructure(bytes)
      : hasBytes(bytes, 0, [255, 216, 255]) &&
        hasBytes(bytes, bytes.length - 2, [255, 217]);
  if (!signature) throw new Error("图片内容不完整或与文件格式不符");
  const url = URL.createObjectURL(new Blob([bytes], { type }));
  try {
    const image = new Image();
    image.src = url;
    await image.decode();
    if (
      !image.naturalWidth ||
      !image.naturalHeight ||
      image.naturalWidth * image.naturalHeight > 20000000
    )
      throw new Error("图片尺寸不可用");
  } catch {
    throw new Error("图片无法解码，请选择完整的 JPG 或 PNG");
  } finally {
    URL.revokeObjectURL(url);
  }
}
function invalidPdf() {
  throw new Error("PDF 无法读取或不受支持；请使用完整、未加密的普通 PDF");
}
function validatePdf(bytes) {
  // This small checker supports ordinary non-incremental PDFs with classic xref tables.
  // It resolves the root/page tree and referenced content, but is not a security scanner.
  const text = new TextDecoder("latin1").decode(bytes);
  if (!/^%PDF-(?:1\.[0-7]|2\.0)(?:\r\n|\r|\n)/.test(text)) invalidPdf();
  const end = /startxref\s+(\d+)\s+%%EOF\s*$/.exec(text);
  if (!end) invalidPdf();
  const xrefAt = Number(end[1]);
  if (
    !Number.isSafeInteger(xrefAt) ||
    text.slice(xrefAt, xrefAt + 4) !== "xref"
  )
    invalidPdf();
  const trailerAt = text.indexOf("trailer", xrefAt + 4);
  if (trailerAt < 0 || trailerAt >= end.index) invalidPdf();
  const trailer = /^trailer\s*<<([\s\S]*?)>>\s*$/.exec(
    text.slice(trailerAt, end.index),
  );
  if (!trailer || /\/(?:Encrypt|Prev|XRefStm)\b/.test(trailer[1])) invalidPdf();
  const root = /\/Root\s+(\d+)\s+(\d+)\s+R\b/.exec(trailer[1]);
  const sizeMatch = /\/Size\s+(\d+)\b/.exec(trailer[1]);
  if (!root || !sizeMatch) invalidPdf();
  const size = Number(sizeMatch[1]);
  if (!Number.isSafeInteger(size) || size < 2 || size > 10000) invalidPdf();
  const lines = text
    .slice(xrefAt + 4, trailerAt)
    .trim()
    .split(/\r\n|\r|\n/);
  const entries = new Map();
  for (let line = 0; line < lines.length;) {
    const section = /^(\d+)\s+(\d+)\s*$/.exec(lines[line++]);
    if (!section) invalidPdf();
    const first = Number(section[1]),
      count = Number(section[2]);
    if (
      !Number.isSafeInteger(first) ||
      !Number.isSafeInteger(count) ||
      count < 1 ||
      first + count > size ||
      line + count > lines.length
    )
      invalidPdf();
    for (let index = 0; index < count; index++) {
      const entry = /^(\d{10})\s+(\d{5})\s+([nf])\s*$/.exec(lines[line++]);
      if (!entry) invalidPdf();
      const id = first + index;
      if (entries.has(id)) invalidPdf();
      entries.set(id, {
        offset: Number(entry[1]),
        generation: Number(entry[2]),
        inUse: entry[3] === "n",
      });
    }
  }
  function object(id, generation) {
    const entry = entries.get(Number(id));
    if (
      !entry?.inUse ||
      entry.generation !== Number(generation) ||
      entry.offset >= xrefAt
    )
      invalidPdf();
    const begin = text.slice(entry.offset);
    const header = new RegExp(
      `^${Number(id)}\\s+${Number(generation)}\\s+obj\\b`,
    ).exec(begin);
    if (!header) invalidPdf();
    const endObject = text.indexOf("endobj", entry.offset + header[0].length);
    if (endObject < 0 || endObject >= xrefAt) invalidPdf();
    const body = text.slice(entry.offset + header[0].length, endObject);
    const stream = /\bstream(?:\r\n|\r|\n)/.exec(body);
    if (stream) {
      const length = /\/Length\s+(\d+)\s*(?:\/|>>)/.exec(
        body.slice(0, stream.index),
      );
      if (!length) invalidPdf();
      const finish = stream.index + stream[0].length + Number(length[1]);
      if (
        !Number.isSafeInteger(finish) ||
        !/^(?:\r\n|\r|\n)?endstream\b/.test(body.slice(finish))
      )
        invalidPdf();
    }
    return body;
  }
  // Check every live cross-reference before resolving the catalog.
  for (const [id, entry] of entries)
    if (entry.inUse) object(id, entry.generation);
  const catalog = object(root[1], root[2]);
  if (!/\/Type\s*\/Catalog\b/.test(catalog)) invalidPdf();
  const pagesRef = /\/Pages\s+(\d+)\s+(\d+)\s+R\b/.exec(catalog);
  if (!pagesRef) invalidPdf();
  const visited = new Set();
  function countPages(id, generation, depth) {
    if (depth > 32 || visited.has(`${id}:${generation}`)) invalidPdf();
    visited.add(`${id}:${generation}`);
    const body = object(id, generation);
    if (/\/Type\s*\/Page\b/.test(body)) {
      const contents = /\/Contents\s+(\d+)\s+(\d+)\s+R\b/.exec(body);
      if (contents) object(contents[1], contents[2]);
      return 1;
    }
    if (!/\/Type\s*\/Pages\b/.test(body)) invalidPdf();
    const kids = /\/Kids\s*\[([^\]]*)\]/.exec(body);
    const count = /\/Count\s+(\d+)\b/.exec(body);
    if (!kids || !count) invalidPdf();
    const refs = [...kids[1].matchAll(/(\d+)\s+(\d+)\s+R\b/g)];
    if (!refs.length || kids[1].replace(/(\d+)\s+(\d+)\s+R\b/g, "").trim())
      invalidPdf();
    const total = refs.reduce(
      (sum, ref) => sum + countPages(ref[1], ref[2], depth + 1),
      0,
    );
    if (total !== Number(count[1])) invalidPdf();
    return total;
  }
  if (!countPages(pagesRef[1], pagesRef[2], 0)) invalidPdf();
}
async function validateAssetBytes(bytes, type) {
  if (type === "application/pdf") return validatePdf(bytes);
  if (type === "image/png" || type === "image/jpeg")
    return validateImage(bytes, type);
  throw new Error("文件格式不受支持");
}
function readDataUrl(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.addEventListener("load", () => resolve(reader.result));
    reader.addEventListener("error", () =>
      reject(new Error("本地文件读取失败")),
    );
    reader.readAsDataURL(file);
  });
}
function bytesFromDataUrl(data, type) {
  const prefix = `data:${type};base64,`;
  if (typeof data !== "string" || !data.startsWith(prefix))
    throw new Error("文件内容不完整");
  try {
    return Uint8Array.from(atob(data.slice(prefix.length)), (character) =>
      character.charCodeAt(0),
    );
  } catch {
    throw new Error("文件内容不完整");
  }
}
