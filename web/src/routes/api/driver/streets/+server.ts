import { json } from '@sveltejs/kit';
import { driverFromRequest } from '#lib/server/auth.js';
import { db } from '#lib/server/db.js';
import { api, fail } from '#lib/server/http.js';
import { referenceStorm } from '#lib/server/tracking.js';
import type { FeatureCollection } from '#lib/types.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async ({ request }) => {
	const truck = await driverFromRequest(request);
	if (!truck) fail(401, 'Sign in again');
	const storm = await referenceStorm();
	const [row] = await db()<{ fc: FeatureCollection }[]>`
		SELECT json_build_object(
			'type', 'FeatureCollection',
			'features', coalesce(json_agg(json_build_object(
				'type', 'Feature',
				'geometry', ST_AsGeoJSON(s.geom, 6)::json,
				'properties', json_build_object(
					'id', s.id, 'name', s.name, 'route_number', r.number, 'plowed_at', lp.passed_at
				)
			)), '[]'::json)
		) AS fc
		FROM streets s
		LEFT JOIN LATERAL (
			SELECT pr.number FROM plan_tasks pt
			JOIN plans p ON p.id = pt.plan_id AND p.status = 'published'
			JOIN plan_routes pr ON pr.id = pt.route_id
			WHERE pt.street_id = s.id LIMIT 1
		) r ON true
		LEFT JOIN LATERAL (
			SELECT max(passed_at) AS passed_at FROM street_passes
			WHERE street_id = s.id AND storm_id = ${storm?.id ?? null}
		) lp ON true`;
	return json(row.fc);
});
