declare const __APP_VERSION__: string;
declare const __BUILD_NUMBER__: string;
declare const __GIT_SHA__: string;

export const version = {
	version: __APP_VERSION__,
	build: __BUILD_NUMBER__,
	sha: __GIT_SHA__,
	get label(): string {
		return this.build !== '0' ? `v${this.version} (build ${this.build})` : `v${this.version}`;
	}
};
