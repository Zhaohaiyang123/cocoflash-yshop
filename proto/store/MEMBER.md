
# Member screens for the editable store prototype

The owner delegated the visual decision for this run. Keep [the approved phone shell](index.html). The individual visual frames below extend its controls. The edited HTML and CSS of the additional screens are available in the local [design worktree](../../out/worktrees/codex/cocoflash-member-design/proto/store/index.html) at `3031c771daf3d3be74f8cdcc8eeefae4800d29d6`. The rejected demo logic is excluded. Only these screen states are lead-approved for the application. Recheck the rendered Mini Program separately. These are layout decisions for FR-01/02/03/06, not additional business rules.

| Screen | Top | Main | Bottom action |
|---|---|---|---|
| 选购 (entry) | Search, store qualification shortcut and current identity | Category rail, product image and name, preferred specification and real price | Open cart with selected box count and subtotal; three tabs: shopping, orders, profile |
| 购物车 | Select eligible items | Image, exact specification, quantity, reason beside a disabled item | Selected estimate and explicit review |
| 登录 | Benefit and explanation | WeChat phone consent or clearly labelled local-test profile | Stay a guest or return, retain selected items |
| 合并购物车 | Confirm who is buying | Guest lines and current member basket | Only explicit consent transfers, refusal keeps guest items |
| 核对订单 | Selected address, change address | Original and revised line amounts, fee and price tier, required acknowledgements | Exact amount and single submission |
| 收货地址 | Back | Manual contact and address fields | Save or cancel to previous flow, keep purchase choices |
| 我的 | Distinct active identity | Qualification and address shortcuts, dated results and clear next steps | Sign out without exposing the previous member |
| 订单 | Original number and status | Repeatable lines, role-specific amount, paid vs due | Detail and permitted actions on this order |
| 物流 | Warehouse confirmation separate from dispatch | Each genuine waybill and its exact quantities, outstanding items and unverified lot | Refresh this order, no pretend scans |

## Unavailable stock state

```text
┌────────────────────────────────────┐
│ 购物车                  重新核对库存 │
│ [图] 商品名   规格                    │
│      暂时缺货，已选 1 盒        移除 │
│      这件商品暂时不能结账            │
│                                    │
│ 可结算的商品合计              去核对 │
└────────────────────────────────────┘
```

Removing a cart row does not establish that the SKU is available again. A new server result for that SKU, role and quantity must succeed before purchase. A missing reply leaves the item unconfirmed. Preserve the other lines. In the application every displayed total must be derived from current entries, and the authoritative checkout price comes from a fresh server quote. Never import the demo's locally generated order IDs, examples, sign-in switches or stock changes.

The [independent visual review](../../out/reports/member-design-correction.md) found 36/36 geometry checks on 12 frames at 320, 390 and 430 px. It refuted the remove and re-add action in 3/3 demonstration trials. That prototype branch remains frozen and unmerged.
