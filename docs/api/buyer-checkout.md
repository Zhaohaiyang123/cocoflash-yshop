# Buyer and checkout API handoff

This is the interface plan for the next local slice. PLAN FR-01, FR-03,
FR-04 and FR-12 govern the business rules. The accepted editable checkout
at `cea9889` shows the customer flow. The existing yshop member identity
owns a single purchase subject. The operator's account and the customer's
account remain different kinds of principals. Both clients use yshop's
`CommonResult` envelope and normal login/permission infrastructure.

| Entry | Public wire responsibility |
| --- | --- |
| App GET `/member/cocoflash/buyer` | Return the logged-in member's effective role, subject reference, qualification state and expiration. A pending or expired qualification has no procurement-price authority. |
| App POST `/member/cocoflash/application` and GET `/member/cocoflash/application/mine` | Submit or read a versioned application for the current member. Include the requested role, business identity and private proof references. Return an application number, current state and a specific reason for further material when applicable. |
| Admin GET `/member/cocoflash/qualification/page` and GET `/member/cocoflash/qualification/detail` | Authorized customer staff can inspect applications and their history. A product-only account cannot read applicant files. |
| Admin PUT `/member/cocoflash/qualification/review` | Review a specified application and its expected version. Bind an existing subject only after checking its identity. Keep the reviewing staff ID, time, prior state and decision. A conflict is visible for human resolution. |
| App POST `/order/cocoflash/quote` | Accept selected local SKU IDs and whole box counts with the customer's own delivery address. Resolve the current buyer role, source availability, publication, price and rules on the server. Return per-line amounts, selected boxes, missing boxes for wholesale, goods total, freight, total in fen, rule version and a quote revision for reconfirmation. |
| Admin query/update of checkout configuration | An authorized settings operator can read and version the wholesale threshold and freight for the isolated store. Tests may use the example 10 boxes and 800 fen. Production requires its own explicit rules. |

The catalog's customer price and the checkout price use the same trusted
buyer context. An ordinary client cannot request a wholesale identity, set
a price or select another customer's order. Use the explicit test login only
with a local synthetic member and the configured loopback origin. Real
WeChat sign-in, merchant payments and production publishing remain separate
acceptance activities.

An approved staff member can reproduce qualification expiry on isolated
data. The next purchase uses the latest valid identity. An unpaid
procurement order loses its payment entry. An already paid, unshipped
procurement order follows the manual hold in D05, keeping the original
amount and evidence. Future order submission will re-evaluate the quote
and persist the original lines and rules on one order number. A cart or
quote alone does not reserve stock.

## Local buyer evaluation readiness

Three distinct local accounts now exist solely in the installed synthetic
evaluation. The normal yshop member password login and self-profile lookup
returned the correct database identity for each account, across two runs.
The second setup added zero rows. All three are ordinary members before
qualification approval. Their intended evaluation scenarios are retail,
optical-store application and wholesale application. Login details are
kept in the private 0600 `.local-run/cocoflash-eval/buyer-accounts.json`
on the owner's Mac. No SMS or network vendor is involved. The product's
qualification screen, role resolution and checkout still require their own
normal service tests.

## Qualification service handoff

The purchase identity is derived from the existing authenticated yshop
member ID and tenant. A visitor or ordinary member sees retail prices.
A submitted or returned application never grants the requested role.
Only an approved, currently eligible subject supplies a store or wholesale
tier. Keep the normalized business identity reserved across expiry or
suspension. A duplicate application or mismatching historic name remains
available for human correction, without a second approved subject.

Private proof is registered against a real member and a private document
purpose. Return an opaque reference for the application form. The member
or authorized customer reviewer can request a time-limited view and
must still be entitled to the document when it is read. Keep file bytes,
full phone numbers, documents and tokens out of logs. A public retail
registration reference is a different purpose. The staff decision requires
an expected version and records the staff identity, time, previous state
and reason. Scope and expiry are compared at request time. Paid or unpaid
order outcomes still follow D05 once order integration exists.

The member implementation uses role values `RETAIL`, `STORE` and
`WHOLESALE`. The application includes `version, role, businessName,
businessCode, contactName, contactPhone, businessScope, validUntil,
proofId`. The staff decision includes `id, version, decision, reason,
existingSubjectId, verifiedIdentity, verifiedScope`. For the normal
member routes, POST `/member/cocoflash/proof` uploads the applicant's
file and POST `/member/cocoflash/proof/{id}/ticket` issues a short-lived
view reference. The app and authorized staff each read their own
`/member/cocoflash/proof/view` entry. The internal member API
`BuyerQualificationApi.effectiveBuyer(tenantId, memberId)` supplies
role, subject ID, state and qualification end date for later pricing.

## Buying from a saved quote

This wire contract coordinates the native cart and the Java order module during implementation. The local fixture uses normal member login and yshop’s own address list. It has no company payment credentials. The catalog, quote, order and payment portions each need their own acceptance record.

| Action | Proposed request and result |
| --- | --- |
| Refresh a quote | POST `/app-api/order/cocoflash/quote` with `addressId`, `lines: [{skuId, boxes}]` and optional `previousQuoteId`. The authenticated server returns `{quoteId, snapshot, requiresConfirmation}`. The snapshot contains `role, subjectId, qualificationState, validUntil, addressId, address, ruleVersion, wholesaleMinimum, lines, boxes, missingBoxes, goodsFen, freightFen, totalFen, canSubmit, reason`. Without a configured rule, version, freight and total remain unset and the snapshot gives a reason. Repeated references to the same SKU represent one combined quantity. |
| Read a line | Each quote line includes `skuId, productId, displayName, values, erpInstance, erpSkuId, boxes, unitFen, lineFen, availableBoxes, buyable, reason`. Use an explicit reason when eligibility or a price is missing. Only eligible selected boxes contribute to the wholesale minimum. A blocked selected line must be addressed or deselected before order submission. |
| Accept a changed quote | Show the previous and current unit price, quantity or freight where applicable. After reading the current amount the shopper explicitly accepts the new quote. A confirmed obsolete snapshot before order creation returns yshop’s normal success envelope with `data.code="QUOTE_CHANGED_BEFORE_ORDER"` and `data.orderCreated=false`. This is the only result that lets the client release the old intent and re-quote. A known created order returns `data.orderCreated=true, orderNo, state`. A timeout preserves its original intent. |
| Submit an order | POST `/app-api/order/cocoflash/submit` with the accepted `quoteId` and one stable `submissionKey`. Persist the intent on the device before the first submit and use it again on a timeout, duplicate click or return to the page. The server verifies the same member, address, current prices and eligibility. It freezes the line descriptions, ERP IDs, buyer subject, rule version, quantities, amount and address on a single original order. |
| Read order progress | GET `/app-api/order/cocoflash/detail?orderNo=...` reports each real line, state, short reason, last confirmed time, any shortage and available actions. Only a fully verified lock on every submitted line supplies the payment deadline. Refreshing or reopening the order uses the same stored deadline. |

During isolated merchant development the inventory and payment simulators have separate durable records and a named local test profile. Test controls belong outside the customer shopping and staff production routes. The customer uses the same quote, submit, order and payment-status entry points. The later mock can simulate a lost response or a second parcel. The application must look up the original vendor reference before deciding to continue. The catalog’s last-read stock is display data. The sole source of actual shared inventory remains Jackyun. See [the ERP data contract](../erp/DATA_CONTRACT.md).

## Original order list and payment rehearsal

Use GET `/app-api/order/cocoflash/list?page=1&pageSize=20`, GET `/app-api/order/cocoflash/detail?orderNo=...`, and POST `/app-api/order/cocoflash/cancel` with the member's original `orderNo`. An order exposes its immutable `snapshot`, original `lines` with stable `lineId`, `state, reason, shortages, paymentDeadline, canPay`. The list returns an array inside yshop's envelope. Refresh a previously created original order through its existing number. For an uncertain send, submit with the original key.

For the local payment work the normal member entry is POST `/app-api/order/cocoflash/payment/prepare` with the original `orderNo`. The proposed response identifies the payment mode and fixed server amount, the original order, a stable payment request reference, and its deadline. Only the explicit local provider accepts POST `/app-api/order/cocoflash/payment/mock-confirm` for that member's current `orderNo, requestId`. The application records the simulator's own result and actual time. A normal query or POST `/app-api/order/cocoflash/payment/refresh` reads the same original payment and order, including an uncertain receipt, a qualification hold or a refund. The real WeChat JSAPI channel will need its own authorized contract and acceptance. The old merchant notification handler supplies too few facts by itself for CocoFlash to treat an order as paid.

For the optional post-cancellation cart action, POST `/app-api/order/cocoflash/restore-cart` with `orderNo, restoreKey`. The local client saves its key first. A confirmed, member-owned cancellation returns yshop success envelope data `{code:"RESTORED", orderNo, lines}`; each line has `lineId, skuId, productId, displayName, values, boxes, unitFen`. The same claim can safely reread its lines. A different key for the already claimed original gets `{code:"ALREADY_RESTORED", orderNo, lines:[]}`. The device stores the cart update and its applied marker in one write. Pending fund closure does not make the cart restoration eligible.

## Parcel readback handoff

The local member shipment entry is GET `/app-api/order/cocoflash/shipment?orderNo=...`. Use the member's own original order. The initially proposed response has `orderNo, state, orderedBoxes, shippedBoxes, outstandingBoxes, packages, incompleteReason`. Each validated parcel has an external parcel ID, carrier, tracking number, separate dispatch, pickup and signature times, and positive quantities by original `lineId`, ERP SKU and lot. A dedicated warehouse job is tied to the existing sale and handoff. The merchant app reads this external record and shows partial versus fully shipped results. If evidence cannot be read completely or a lot is absent, retain the last proven information and explain which fact needs checking. The fixture stays outside customer and ordinary staff controls.
