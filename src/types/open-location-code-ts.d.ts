declare module "@erikmichelson/open-location-code-ts" {
  export interface CodeArea {
    latitudeCenter: number;
    longitudeCenter: number;
    latitudeLo: number;
    longitudeLo: number;
    latitudeHi: number;
    longitudeHi: number;
    codeLength: number;
  }
  export function decode(code: string): CodeArea;
  export function isFull(code: string): boolean;
  export function isShort(code: string): boolean;
  export function recoverNearest(code: string, latitude: number, longitude: number): string;
}
