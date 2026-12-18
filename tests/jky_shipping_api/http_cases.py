"""Controls for the local synthetic native-shipment HTTP rehearsal.

The caller owns the isolated app, synthetic transport and disposable database. Supply
its normal authenticated HTTP clients, mode switch and receipt save/restore callbacks.
No URLs, credentials, supplier, database or test server are opened by this module.
"""


def tracking_collision_cases(*, original, current, buyer, other, staff, setmode,
                             shipment, staff_tracking, events, lose_receipt,
                             restore_receipt, check):
    """Both originals are already paid and have separate two-package observations.

    ``shipment(client, order, ok=False)`` returns the raw API envelope when ok is
    false; with ok=True it returns the data. ``PK_TAKEN`` makes the current order's
    feed repeat the first order's waybill. Receipt callbacks save/remove and restore
    the exact historical receipt in the disposable fixture, with no recreation.
    """
    own = {"PFX" + current, "PFY" + current}
    foreign = {"PFX" + original, "PFY" + original}
    setmode("PK_GOOD")
    baseline = shipment(buyer, current, ok=True)
    check({p["trackingNo"] for p in baseline["packages"]} == own,
          "current original has its own two proven packages")
    setmode("PK_TAKEN")
    for client, label in ((buyer, "member"), (staff, "staff")):
        view = shipment(client, current, ok=True)
        tracks = {p["trackingNo"] for p in view["packages"]}
        check(view["orderNo"] == current and tracks == own and not tracks.intersection(foreign)
              and bool(view.get("incompleteReason")),
              label + " retains only its original packages and flags conflict")
    check(staff_tracking("PFX" + original) == original,
          "tracking collision preserves historical owner")
    check(staff_tracking("PFX" + current) == current,
          "tracking collision preserves current original owner")
    before = list(events())
    denied = shipment(other, current, ok=False)
    check(denied.get("code") != 0 and not denied.get("data") and list(events()) == before,
          "other member denied without supplier read")
    lose_receipt(current)
    try:
        before = list(events())
        for client, label in ((buyer, "member"), (staff, "staff")):
            denied = shipment(client, current, ok=False)
            check(denied.get("code") != 0 and not denied.get("data"),
                  label + " cannot use prior packages after receipt loss")
        check(list(events()) == before, "receipt loss blocks supplier read")
    finally:
        restore_receipt(current)
    setmode("PK_GOOD")
    recovered = shipment(buyer, current, ok=True)
    check({p["trackingNo"] for p in recovered["packages"]} == own,
          "exact restored receipt allows same original packages")
