import * as pdfjsLib from "./pdf.mjs";
if (typeof globalThis !== "undefined" && typeof globalThis.__resolvePdfjs === "function") {
  globalThis.__resolvePdfjs(pdfjsLib);
}
