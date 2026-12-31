const values: Record<string, string> = {
  'offline-resources-1x': '/assets/100-offline-sprite.png',
  'offline-resources-2x': '/assets/200-offline-sprite.png'
};

export const loadTimeData = {
  valueExists(key: string): boolean {
    return Object.prototype.hasOwnProperty.call(values, key);
  },
  getString(key: string): string {
    return values[key] ?? '';
  },
  getValue(key: string): string {
    return values[key] ?? '';
  }
};