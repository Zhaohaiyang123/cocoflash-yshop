# Store design prototype

Open `index.html` for the mobile storefront and `admin.html` for the desktop staff console. Both work from `file:` with local, synthetic data. No network, account, payment, ERP operation, upload, or persistence is involved.

The campaign and product images are illustrations, not photographs or evidence of actual SKUs. The storefront opens directly to shopping; search accepts Chinese composition. The three tabs are shopping, orders and profile. The store qualification shortcut opens the public information demo. The product categories and order filters use the example data. Cart quantities and sample orders remain in the current page session.

The staff console starts with a healthy simulated sync. Choose **模拟同步失败** to see an explanatory failure; **重试同步** then returns to the healthy sample state. The editor can change the three prices, choose an illustrative image and change publication status. Prices may be left blank for individual roles, which disables only that role. Drafts may have no prices. Publication requires at least one positive price and an image; zero, negative, or more than two decimal places are rejected. These changes do not persist after reload. The order lookup accepts `CF202612120001` or either displayed sample waybill and shows both packages.
