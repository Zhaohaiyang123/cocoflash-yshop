// Enabled only by an explicit local catalog build configuration.
export const catalogMode = !['false', '0'].includes(import.meta.env.VITE_COCOFLASH_CATALOG)
export const catalogApiBase = import.meta.env.VITE_COCOFLASH_API_BASE || ''
