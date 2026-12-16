/** Small HTML map markers with inline SVG icons (no sprite or font downloads needed). */

const ICONS: Record<string, string> = {
	hospital: '<path d="M10 5h4v5h5v4h-5v5h-4v-5H5v-4h5z" fill="#fff"/>',
	school:
		'<path d="M12 5 3 9.5 12 14l7-3.5V16h2V9.5z M7 13v3.2c0 1.6 2.3 2.8 5 2.8s5-1.2 5-2.8V13l-5 2.5z" fill="#fff"/>',
	fire: '<path d="M12.5 4s.8 2.6-1.4 5c-1.3 1.4-3.1 2.8-3.1 5.5A4.2 4.2 0 0 0 12 19a4.2 4.2 0 0 0 4-4.3c0-2-1.2-3-1.2-3s.1 1.8-1.2 2.4c0 0 .9-3.3-1.1-6.1z" fill="#fff"/>',
	townhall:
		'<path d="M12 4 4 8v2h16V8zM6 11h2v6H6zm5 0h2v6h-2zm5 0h2v6h-2zM4 18h16v2H4z" fill="#fff"/>',
	depot: '<path d="M3 10 12 5l9 5v9h-3v-7H6v7H3zM7 13h10v2H7zm0 3h10v2H7z" fill="#fff"/>',
	salt: '<path d="M12 6 4 18h16z" fill="#fff"/><path d="M12 10.5 8.3 16.5h7.4z" fill="currentColor"/>',
	truck:
		'<path d="M3 7h11v7H3zM14 10h4l3 3v1h-7zM6.5 17.5a1.6 1.6 0 1 0 0-.01zm11 0a1.6 1.6 0 1 0 0-.01z" fill="#fff"/><path d="M2 15h20v1.2H2z" fill="#fff"/>'
};

const COLORS: Record<string, string> = {
	hospital: '#d64545',
	school: '#d48806',
	fire: '#e0582f',
	townhall: '#0b2545',
	depot: '#0b2545',
	salt: '#6b7c93',
	truck: '#1f6fd1'
};

export function markerElement(kind: string, title: string, size = 28, color?: string): HTMLElement {
	const el = document.createElement('div');
	const fill = color ?? COLORS[kind] ?? '#0b2545';
	el.className = 'pm-marker';
	el.title = title;
	el.setAttribute('role', 'img');
	el.setAttribute('aria-label', title);
	el.style.cssText = `width:${size}px;height:${size}px;border-radius:50%;background:${fill};color:${fill};
		display:grid;place-items:center;border:2px solid #fff;box-shadow:0 2px 6px rgba(11,37,69,.35);cursor:default;`;
	el.innerHTML = `<svg viewBox="0 0 24 24" width="${Math.round(size * 0.62)}" height="${Math.round(size * 0.62)}" aria-hidden="true">${ICONS[kind] ?? ICONS.townhall}</svg>`;
	return el;
}

export function truckElement(title: string, heading: number | null, plowing: boolean): HTMLElement {
	const el = document.createElement('div');
	el.className = 'pm-truck';
	el.title = title;
	const color = plowing ? '#1f6fd1' : '#5d6d7e';
	el.style.cssText = 'width:34px;height:34px;position:relative;';
	const arrow =
		heading === null
			? ''
			: `<div style="position:absolute;inset:-7px;transform:rotate(${heading}deg);pointer-events:none">
				<div style="margin:0 auto;width:0;height:0;border-left:6px solid transparent;border-right:6px solid transparent;border-bottom:9px solid ${color};"></div></div>`;
	el.innerHTML = `${arrow}<div style="position:absolute;inset:0;border-radius:50%;background:${color};border:3px solid #fff;
		box-shadow:0 2px 8px rgba(11,37,69,.4);display:grid;place-items:center">
		<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">${ICONS.truck}</svg></div>`;
	return el;
}
