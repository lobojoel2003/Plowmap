/** Small in-memory sliding-window limiter for login attempts. */
export class RateLimiter {
	private hits = new Map<string, number[]>();

	constructor(
		private readonly limit: number,
		private readonly windowMs: number
	) {}

	private recent(key: string, now: number): number[] {
		const list = (this.hits.get(key) ?? []).filter((t) => now - t < this.windowMs);
		if (list.length) this.hits.set(key, list);
		else this.hits.delete(key);
		return list;
	}

	blocked(key: string, now = Date.now()): boolean {
		return this.recent(key, now).length >= this.limit;
	}

	hit(key: string, now = Date.now()): void {
		const list = this.recent(key, now);
		list.push(now);
		this.hits.set(key, list);
	}

	reset(key: string): void {
		this.hits.delete(key);
	}
}
