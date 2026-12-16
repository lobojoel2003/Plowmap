import {
	getSettings,
	listDepots,
	listSaltSheds,
	listTrucks,
	overlaysGeoJSON,
	streetsGeoJSON
} from '#lib/server/network.js';
import type { LayoutServerLoad } from './$types';

export const load: LayoutServerLoad = async () => {
	const [settings, streets, overlays, trucks, depots, saltSheds] = await Promise.all([
		getSettings(),
		streetsGeoJSON(),
		overlaysGeoJSON(),
		listTrucks(),
		listDepots(),
		listSaltSheds()
	]);
	return { settings, streets, overlays, trucks, depots, saltSheds };
};
