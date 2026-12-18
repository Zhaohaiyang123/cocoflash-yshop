# Product and checkout prototypes

Open [staff product management](index.html), [customer shop](customer.html), or the separate [checkout test launcher](test-launcher.html) directly in a modern browser. All goods, registration information, accounts and addresses are synthetic. No network, ERP, order or payment service is used.

The customer account is fixed when its tab first opens, even before selecting goods. To choose retail, approved optical store or approved wholesale, use the test launcher and select **开始新的模拟账号**. This starts a fresh cart in that browser tab. To change a price, test freight, stock result or lock result during an existing simulation, open the launcher separately, choose the test condition and select **更新测试条件**, then return to the original customer tab. Updating conditions does not change its account.

Quick checks:

1. In the shop, choose actual SKUs and tap **查看购物车**. Change whole-box quantities or remove lines. An optical store can check out one box.
2. For the wholesale example choose 日常采购演示: brown 200 degree ×3, brown 300 degree ×2 and gray 0 degree ×4. Nine boxes are one short. Add one gray box: goods ¥300.00, synthetic freight ¥8.00, total ¥308.00.
3. Use the test launcher to change TEST-E01's price while confirmation is open. Submit or reopen confirmation; the changed price must be accepted before submission. Test freight can be set to zero or another non-negative amount with at most two decimals. If it changes while confirmation is open, accept the new amount before submission. Set stock unknown or zero to see the corresponding block.
4. Choose an unknown lock result and submit. Reopen the original request after refresh; switch the test condition to confirmed and use **用原号再查**. The same request number remains and the 15-minute deadline starts only when confirmation arrives. No real stock is reserved. Payment is an explanation only.
5. Product regression: in staff preview, A's 14.2 mm cannot pair with gray. B has three dimensions, C has one automatically selected SKU, and D displays missing information. ERP fields are read-only. Staff edits last only in that page session.

Customer cart and simulated order state persist in that tab's session storage so refresh does not extend the deadline; a new test account resets it. Clearing browser storage removes the simulation. The test price, freight, threshold, registered material and address are not official business or medical information. No payment, real lock, order or delivery is performed.

## Order, parcel and after-sales screens

Open [the editable order journey](order-journey.drawio) in diagrams.net. Each of the ten tabs is a native-layout screen; its controls, copy and lists can be edited individually. The sample order list links to three fictional orders. Open the partial shipment to inspect its two later parcels and the original line used for a return. The money example is 26,800 fen in goods, 800 fen in freight, then one confirmed 8,800-fen refund against one box. Linked views show different times in the same sample. A button changing design pages does not document an automatic approval, payment or dispatch.

[Editable staff checkout and hold controls](staff-checkout-controls.drawio) has separate unconfigured and configured settings examples. Follow either decision on a paid qualification hold to see its pending original-order actions. A saved operator decision does not certify that funds or a warehouse have already changed.

The [editable staff transaction desk](staff-transaction-desk.drawio) connects the four order lookup numbers with package detail, lot-to-buyer lookup, distinct finance and shipment comparisons and the operator log. All ten panels contain individual editable controls. The names, numbers and amounts are fictional source records.
