# CocoFlash · 可可闪电

A single-store WeChat Mini Program for contact lenses and related products, built on [yshop-drink](https://github.com/guchengwuyue/yshop-drink). The storefront supports retail customers, optical stores and wholesalers. Staff manage product presentation, prices, qualifications, orders and after-sales requests.

| Directory | Contents |
| --- | --- |
| [yshop-drink-boot3](yshop-drink-boot3/) | Java 17 and Spring Boot backend, SQL and integrations |
| [yshop-drink-vue3](yshop-drink-vue3/) | Vue 3 staff console |
| [yshop-drink-uniapp-vue3](yshop-drink-uniapp-vue3/) | UniApp storefront |
| [proto](proto/) | Editable interface prototypes and sample assets |
| [docs/api](docs/api/) | [Catalog](docs/api/catalog.md) and [checkout](docs/api/buyer-checkout.md) notes |
| [tests](tests/) and [tools](tools/) | Local verification suites and test fixtures |

## Development

Use JDK 17, Maven, MySQL 8 and Redis for local backend development. Build from the backend directory with Maven. The admin project uses the package and script versions in its package manifest. Open the storefront with HBuilderX to build the WeChat Mini Program.

This public source snapshot excludes local credentials, operational records, private setup files and historical business data. Supply your own database and service settings in a private environment. Review the [base SQL](yshop-drink-boot3/sql/yixiang-drink-open.sql) and [CocoFlash migrations](yshop-drink-boot3/sql/cocoflash/) before applying them to an empty development database. The public SQL omits historical accounts, sessions and initial business records. Provision local accounts and permissions separately.

The isolated supplier configuration and fixtures refer to synthetic test goods. Do not use those identifiers or sample payment flows for production. Run automated integration checks only against dedicated disposable databases. Some tests reset their entire schema. Real WeChat sign-in, payment and production fulfillment require separate setup and validation.

## Attribution

Based on [yshop-drink at 2e9455a](https://github.com/guchengwuyue/yshop-drink/tree/2e9455a7975e2db0c9792b74590425b9b02d3416). The upstream [MIT license and copyright notice](LICENSE) are retained. Third-party components retain their respective notices.
