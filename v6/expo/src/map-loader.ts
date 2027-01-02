// In-memory host loader for the Expo demo: resolves manifest-relative paths
// without depending on the URL implementation (which is limited on Hermes).

export interface HostLoader {
  resolve(base: string, relativePath: string): string;
  loadText(url: string): Promise<string>;
}

function normalizePath(input: string): string {
  const absolute = input.startsWith('/');
  const parts = input.split('/');
  const out: string[] = [];
  for (const part of parts) {
    if (part === '' || part === '.') continue;
    if (part === '..') {
      if (out.length > 0) out.pop();
    } else {
      out.push(part);
    }
  }
  return `${absolute ? '/' : ''}${out.join('/')}`;
}

function isAbsoluteUrl(value: string): boolean {
  return /^[A-Za-z][A-Za-z0-9+.-]*:\/\//.test(value);
}

export function resolvePath(base: string, relativePath: string): string {
  if (isAbsoluteUrl(relativePath)) return relativePath;
  if (isAbsoluteUrl(base)) {
    const match = /^([A-Za-z][A-Za-z0-9+.-]*:\/\/[^/]*)(\/.*)?$/.exec(base);
    const origin = match ? match[1] : base;
    const basePath = match && match[2] ? match[2] : '/';
    if (relativePath.startsWith('/')) return `${origin}${normalizePath(relativePath)}`;
    const slash = basePath.lastIndexOf('/');
    const dir = slash >= 0 ? basePath.slice(0, slash + 1) : '/';
    return `${origin}${normalizePath(dir + relativePath)}`;
  }
  if (relativePath.startsWith('/')) return normalizePath(relativePath);
  const slash = base.lastIndexOf('/');
  const dir = slash >= 0 ? base.slice(0, slash + 1) : '';
  return normalizePath(dir + relativePath);
}

/** Loader backed by a flat { url: text } table (works on Hermes and in Node). */
export function createMapLoader(files: Record<string, string>, _baseUrl?: string): HostLoader {
  const table = new Map(Object.entries(files));
  return {
    resolve: (base, relativePath) => resolvePath(base, relativePath),
    async loadText(url) {
      const text = table.get(url);
      if (text === undefined) throw new Error(`File not found: ${url}`);
      return text;
    },
  };
}
