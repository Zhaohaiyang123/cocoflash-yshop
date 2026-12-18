export function shipmentEvidence(s: any): { confirmed: any[]; boxes: number; consistent: boolean; missingLot: boolean }
export function shipmentText(s: any): string
export function orderStateWithShipment(state: string, s: any, fallback: (state: string) => string): string
export function createShipmentRefresh(config: { current: () => string | null; fetchResult: (orderNo: string) => Promise<any>; apply: (result: any) => void; status: (status: string, message?: string) => void }): { invalidate: () => void; refresh: (orderNo: string) => Promise<void> }
export function keepShipmentEvidence(previous: any, incoming: any): any
export function shipmentFailureMessage(error: any): string
