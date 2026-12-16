from __future__ import annotations

import networkx as nx

from plowmap_solver.osm import apply_poi_priorities, network_from_graph

from .conftest import ll


def _graph() -> nx.MultiDiGraph:
    """A tiny graph shaped like osmnx output (unprojected, two-way edges stored twice)."""
    g = nx.MultiDiGraph()
    pts = {1: (0, 0), 2: (300, 0), 3: (600, 0), 4: (300, 300), 5: (300, -200), 6: (900, 0)}
    for n, (x, y) in pts.items():
        lon, lat = ll(x, y)
        g.add_node(n, x=lon, y=lat)

    def two_way(u: int, v: int, **data: object) -> None:
        g.add_edge(u, v, 0, oneway=False, reversed=False, **data)
        g.add_edge(v, u, 0, oneway=False, reversed=True, **data)

    two_way(1, 2, osmid=10, highway="residential", name="Elm St", length=300.0, maxspeed="25 mph")
    two_way(2, 3, osmid=11, highway="secondary", name="Main St", length=300.0, lanes="4")
    g.add_edge(
        2, 4, 0, osmid=12, highway="residential", name="Church St", oneway=True, length=300.0
    )
    two_way(2, 5, osmid=13, highway="service", service="driveway", length=200.0)
    two_way(3, 6, osmid=14, highway="trunk", ref="Route 9", length=300.0)
    two_way(4, 1, osmid=15, highway="residential", name="Hill Rd", incline="12%", length=420.0)
    return g


def test_two_way_edges_are_merged_and_filtered() -> None:
    streets = network_from_graph(_graph())
    names = sorted(s.name for s in streets)
    assert names == ["Church St", "Elm St", "Hill Rd", "Main St", "Route 9"]
    by_name = {s.name: s for s in streets}
    assert by_name["Church St"].oneway and by_name["Church St"].lanes == 1
    assert by_name["Main St"].lanes == 4 and by_name["Main St"].priority == 1
    assert by_name["Elm St"].priority == 3
    assert abs((by_name["Elm St"].speed_kph or 0) - 40.23) < 0.01
    assert not by_name["Route 9"].required and "state" in by_name["Route 9"].tags
    assert "hill" in by_name["Hill Rd"].tags
    assert by_name["Route 9"].cul_de_sac  # node 6 is a dead end
    assert not by_name["Elm St"].cul_de_sac


def test_pois_raise_priority() -> None:
    streets = network_from_graph(
        _graph(),
        pois=[
            {"kind": "hospital", "lon": ll(-200, -100)[0], "lat": ll(-200, -100)[1]},
            {"kind": "school", "lon": ll(300, 330)[0], "lat": ll(300, 330)[1]},
            {"kind": "cafe", "lon": ll(150, 30)[0], "lat": ll(150, 30)[1]},
        ],
    )
    by_name = {s.name: s for s in streets}
    assert by_name["Elm St"].priority == 1 and "hospital" in by_name["Elm St"].tags
    assert "school" in by_name["Church St"].tags and by_name["Church St"].priority == 2
    assert "cafe" not in {t for s in streets for t in s.tags}


def test_apply_poi_priorities_no_pois() -> None:
    streets = network_from_graph(_graph())
    before = [s.priority for s in streets]
    apply_poi_priorities(streets, [])
    assert [s.priority for s in streets] == before
