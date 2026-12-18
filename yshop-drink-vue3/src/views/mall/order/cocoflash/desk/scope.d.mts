export function createRequestScope(): { begin: () => number; invalidate: () => void; owns: (ticket: number) => boolean }
