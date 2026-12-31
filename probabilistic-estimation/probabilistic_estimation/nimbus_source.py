"""Read-only connector to the Nimbus Air PostgreSQL database (ndc-offer-design).

Connection string comes from the environment variable NDC_DB_URL, for example
    postgresql://user:password@127.0.0.1:5432/dbname
It is never stored in this project. Every session is set to read-only.

Tables used:
    experiments              experiment definitions (discount %, test %, metric, dates)
    experiment_shoppers      one row per enrolled shopper: cohort, orders, revenue
    offers                   every offer shown and ordered: first adult fare, experiment tags, segment
    ordered_offers, orders   which offers were bought and whether the order is CONFIRMED
    flight_segments          flight segments (for the aircraft code)
    aircraft                 seat layout (for capacity)

Limitation: there is no log of searches that did not book, so demand curves and bandit
replays cannot be built from this database alone. See `experiment_arc_elasticity`.
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Iterable

ENV_VAR = "NDC_DB_URL"


@dataclass(frozen=True)
class ExperimentMeta:
    experiment_id: str
    discount_percent: float
    test_percent: float
    metric: str | None
    start_date: str | None
    end_date: str | None
    lifecycle: str | None


@dataclass(frozen=True)
class ShopperOutcome:
    experiment_id: str
    cohort: str  # 'TEST' or 'CONTROL'
    orders: int
    revenue: float


@dataclass(frozen=True)
class OfferRecord:
    offer_id: str
    segment_id: str | None
    fare: float | None  # first adult offer item, total amount
    experiment_tags: tuple[str, ...]  # promotion codes that start with 'EXP-'


def connect(url: str | None = None):
    """Open a read-only connection. Requires the psycopg package."""
    url = url or os.environ.get(ENV_VAR)
    if not url:
        raise RuntimeError(f"Set {ENV_VAR} to a PostgreSQL URL to connect to the Nimbus database")
    try:
        import psycopg
    except ImportError as exc:  # pragma: no cover - depends on environment
        raise RuntimeError("Install psycopg: pip install \"psycopg[binary]\"") from exc
    conn = psycopg.connect(url, connect_timeout=5)
    conn.execute("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY")
    return conn


def fetch_experiments(conn) -> list[ExperimentMeta]:
    rows = conn.execute(
        """
        SELECT id,
               (body->>'discountPercent')::numeric,
               (body->>'testPercent')::numeric,
               body->>'metric', body->>'startDate', body->>'endDate', body->>'lifecycle'
        FROM experiments
        ORDER BY seq
        """
    ).fetchall()
    return [
        ExperimentMeta(
            experiment_id=r[0],
            discount_percent=float(r[1] or 0),
            test_percent=float(r[2] or 0),
            metric=r[3],
            start_date=r[4],
            end_date=r[5],
            lifecycle=r[6],
        )
        for r in rows
    ]


def fetch_shopper_outcomes(conn) -> list[ShopperOutcome]:
    rows = conn.execute(
        "SELECT experiment_id, cohort, orders, revenue FROM experiment_shoppers ORDER BY experiment_id, shopper_key"
    ).fetchall()
    return [ShopperOutcome(r[0], r[1], int(r[2]), float(r[3])) for r in rows]


def fetch_offers(conn) -> list[OfferRecord]:
    rows = conn.execute(
        """
        SELECT o.offer_id,
               o.body->'meta'->>'segmentId',
               (o.body->'offer'->'offerItems'->0->'price'->'totalAmount'->>'amount')::numeric,
               COALESCE(
                 (SELECT array_agg(p) FROM jsonb_array_elements_text(
                     COALESCE(o.body->'offer'->'offerItems'->0->'price'->'promotions', '[]'::jsonb)) p
                  WHERE p LIKE 'EXP-%'),
                 ARRAY[]::text[])
        FROM offers o
        """
    ).fetchall()
    return [
        OfferRecord(
            offer_id=r[0],
            segment_id=r[1],
            fare=float(r[2]) if r[2] is not None else None,
            experiment_tags=tuple(r[3] or ()),
        )
        for r in rows
    ]


def fetch_confirmed_bookings_by_segment(conn) -> dict[str, int]:
    rows = conn.execute(
        """
        SELECT o.body->'meta'->>'segmentId', COUNT(*)
        FROM offers o
        JOIN ordered_offers oo ON oo.offer_id = o.offer_id
        JOIN orders ord ON ord.order_id = oo.order_id AND ord.status = 'CONFIRMED'
        GROUP BY 1
        """
    ).fetchall()
    return {r[0]: int(r[1]) for r in rows if r[0]}


def fetch_segment_aircraft(conn) -> dict[str, str]:
    rows = conn.execute("SELECT segment_id, aircraft_code FROM flight_segments").fetchall()
    return {r[0]: r[1] for r in rows}


def fetch_seats_for_aircraft(conn, code: str) -> int:
    """Total seats for an aircraft code, from its seat layout in the aircraft table."""
    row = conn.execute("SELECT body FROM aircraft WHERE id = %s", (code,)).fetchone()
    if row is None:
        raise KeyError(f"no aircraft with code {code}")
    return count_seats(row[0])


def count_seats(layout: dict) -> int:
    """Count seats from a layout dict: rows firstRow..lastRow times seat letters, minus the gaps."""
    total = 0
    for cabin in layout.get("cabins", []):
        letters = sum(1 for ch in cabin.get("columns", "") if ch.isalpha())
        rows = int(cabin["lastRow"]) - int(cabin["firstRow"]) + 1
        total += letters * rows
    return total


def offers_by_cohort(offers: Iterable[OfferRecord], experiment_id: str) -> tuple[list[float], list[float]]:
    """Split offer fares into (test, control) for one experiment, by its promotion tag."""
    test, control = [], []
    for o in offers:
        if o.fare is None:
            continue
        (test if experiment_id in o.experiment_tags else control).append(o.fare)
    return test, control
