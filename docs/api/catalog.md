# Catalog API contract for the first local product slice

The existing yshop product module serves both clients. The controller uses
the existing yshop result envelope (`code`, `data`, `msg`), role permissions,
integer local product/SKU IDs and one MySQL store. The API prefix is
`/admin-api` for staff and `/app-api` for the customer. Operation paths below
come after the prefix. Staff codes and prices are private to the staff API.
The generated Spring OpenAPI operations should expose the same properties.
Product scope and acceptance stay in PLAN, MIG-01, FR-02/08/09/10/12.

| Client and verb | Path | Request and result |
| --- | --- | --- |
| Staff GET | `/product/cocoflash/page` | `pageNo`, `pageSize`, optional `q`, `category`, `status`, `issue`. Returns `{list, total}` of staff products. |
| Staff GET | `/product/cocoflash/detail` | `id`. Returns one staff product. |
| Staff POST | `/product/cocoflash/sync` | No client-supplied catalog or target warehouse. The server reads its configured source and returns `{products, skus, issues}` for this run. All three values are integer counts. |
| Staff PUT | `/product/cocoflash/presentation` | `id, version, displayName, description, image, category, sort, registration, prices`. Returns the updated staff product after validating the complete edit. |
| Staff PUT | `/product/cocoflash/publication` | `id, version, skuIds, published`. Returns the updated staff product. Evaluate each requested SKU and give the blocking SKU and reason when publishing is rejected. |
| Customer GET | `/product/cocoflash/catalog` | Optional `q, category`. Returns a list of customer products that can be displayed. Derive the price tier on the server. A query parameter cannot grant a wholesale price. |

Staff and customer products share `id, displayName, description, image,
category, sort, dimensions, skus`. Each dimension has `key, name, unit`;
each SKU has `id, values, availableBoxes`. Its `values` object maps stable
dimension keys to the source's actual strings. Missing stock is JSON null.
Use only real SKU combinations. Staff additionally receive `sourceCode,
version, registration, status, issues, syncedAt`. Status values are
`DRAFT`, `ON_SALE`, `PARTIAL`, `OFF_SALE`. Issues have `skuId, code,
message`. SKU staff fields are `erpSkuCode, barcode, active, published,
prices, issues`. A prices object has nullable integer-fen fields
`retailFen, storeFen, wholesaleFen`. Edit prices as an array of objects with
`skuId` and these three fields. A missing amount affects that tier.
Customer SKUs carry only their `priceFen, buyable, reason` in addition to
their shared fields. A confirmed zero and an unknown stock have different
reasons. Shared catalog availability is a last-read display snapshot.

The first staff delivery reuses yshop product permissions. Query/detail use `shop:store-product:query`, presentation/publication use `shop:store-product:update`, and manual source sync uses `shop:store-product:create`. A stale edit returns application code 409. The staff client preserves the draft and provides a fresh read. A general publication needs one valid price for at least one tier. Any other missing tier only blocks that tier. The initial customer endpoint resolves anonymous retail.

A registration has `required, number, documentUrl, validUntil` (ISO date).
Requirement is source/category-derived and read-only. Only use synthetic
examples and local sample material in the local fixture profile. The
application keeps edits and publishing state across restart. All mutations
require authenticated yshop staff permission, and each request accepts only
the fields owned by the mall. Legacy product/inventory/order endpoints must
not provide an alternate way to change or buy an ERP-mapped SKU. The upstream
demo can still be run under its original profile independently.

The first vendor source is explicitly local and synthetic. Fresh imports
start unpublished. Incomplete reads keep the last complete product data.
Repeated imports retain local IDs, edits, prices and publication state.
Disable only source-confirmed inactive or revoked items. Keep source errors
locatable. Any real connector is a later, separately evidenced source.

## Source synchronization handoff

The existing staff POST keeps its integer `products`, `skus` and `issues`
counts. The new staff GET `/product/cocoflash/sync-status` uses the same
tenant and product-query permission as the staff list. Its data contains
`source`, `scope`, `lastAttempt` and `lastSuccess`. Either run can be null
before a first attempt. Each run has an ID, UTC start and completion times,
state, a short operator-facing reason, affected source codes and the counts
when known. A completed attempt with unknown stock identifies that item
separately. Staff can refresh the page after a failure or restart and still
see when the last complete product read succeeded.

Source instance, company, warehouse and item scope are chosen by the
server. Store the stable upstream product and SKU identifiers separately
from editable names, barcodes and human-facing item codes. The same real SKU in the same company retains its identity when a read filter changes. Overlapping unsupported warehouse scopes must be rejected before mutation. Existing
synthetic local identifiers and staff edits must survive the upgrade.
Each source page must fit the same scope and cursor chain. Commit the
complete product and SKU changes as one update. An incomplete page
leaves the old product snapshot available and records the failed run.
When product data are complete but stock cannot be confirmed, make
availability unknown for that SKU. A verified numeric zero remains a
distinct observation.

A delta omitting an item cannot revoke it. Apply explicit revocation or
absence from a fully authoritative list only inside that exact scope.
For overlapping reads, an older finishing request cannot replace a newer
success. Compute duplicate true combinations from declared dimension keys
and values for the same active style. Quarantine just the affected SKUs
and re-evaluate them on the next complete read. Known local fixture
dimensions and the single real test product have separate evidence.

The default evaluation uses the synthetic source in its existing MySQL
store. An opt-in Jackyun reader uses a separate isolated database and the
approved company, warehouse and synthetic goods number. Preserve its known
box unit and correlated inventory. Unverified product status or missing
structured selling dimensions leaves the item unpublished. The staff
page must identify which source it is displaying.

## Native product material and history handoff

The material service candidate accepts multipart staff POST
`/product/cocoflash/material` with `productId`, expected product `version`,
`kind` (`IMAGE` or `REGISTRATION`) and `file`. Its result contains
`id, url, kind, mediaType`. Use the ID for authorized staff preview at
GET `/product/cocoflash/material/{id}?productId=…&kind=…`. For selection,
save the returned opaque URL on the existing product presentation. A
file upload alone must not change the current public product. Only the
app endpoint for a current published material serves unauthenticated bytes;
its Content-Type determines the supported image/PDF presentation. The
existing fixed synthetic document remains supported.

Staff GET `/product/cocoflash/history?id=…` supplies entries with
`id, productId, actorId, action, previousVersion, newVersion, before,
after, createdAt`. The two snapshots are structured JSON values. The
staff UI should show the changed prices/publication/material and actual
actor/time. A failed or stale transaction supplies no committed history
entry. These paths are being integrated and must pass the real local
service, native staff and Mini Program checks before release.
