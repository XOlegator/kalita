# Changelog

## [0.33.0](https://github.com/XOlegator/kalita/compare/v0.32.0...v0.33.0) (2026-12-26)


### Features

* account-field validation, accountTo clearing and the receipt-review calculator ([#214](https://github.com/XOlegator/kalita/issues/214)) ([96a858f](https://github.com/XOlegator/kalita/commit/96a858f85f9b0c1b5a0cfc6f0eef71367287cd45))

## [0.32.0](https://github.com/XOlegator/kalita/compare/v0.31.0...v0.32.0) (2026-12-25)


### Features

* **cli:** op list --csv and --all for full journal export ([#211](https://github.com/XOlegator/kalita/issues/211)) ([f65989a](https://github.com/XOlegator/kalita/commit/f65989aaf18c8e5b6eeca87fb7199afe7b5e9149))

## [0.31.0](https://github.com/XOlegator/kalita/compare/v0.30.0...v0.31.0) (2026-12-20)


### Features

* **android:** restyle dictionaries screen and fix receipt capture hints ([#209](https://github.com/XOlegator/kalita/issues/209)) ([a15b3fc](https://github.com/XOlegator/kalita/commit/a15b3fc24a09f38a08c4a469f82485fa4ed566a7))

## [0.30.0](https://github.com/XOlegator/kalita/compare/v0.29.0...v0.30.0) (2026-12-20)


### Features

* add Nextcloud companion cloud receipt inbox ([#207](https://github.com/XOlegator/kalita/issues/207)) ([cd63de1](https://github.com/XOlegator/kalita/commit/cd63de15475ac6e926a755d2e5c593db2c0e3511))

## [0.29.0](https://github.com/XOlegator/kalita/compare/v0.28.2...v0.29.0) (2026-12-19)


### Features

* add first-launch wizard, new X-Cash database creation, and Nextcloud wizard ([#205](https://github.com/XOlegator/kalita/issues/205)) ([ba4715b](https://github.com/XOlegator/kalita/commit/ba4715b5875a1f819d987f09a2697328fa1138b9))

## [0.28.2](https://github.com/XOlegator/kalita/compare/v0.28.1...v0.28.2) (2026-12-19)


### Build System

* **android:** add Fastlane phone screenshots and update F-Droid category ([#204](https://github.com/XOlegator/kalita/issues/204)) ([e709424](https://github.com/XOlegator/kalita/commit/e709424ba82ac7e6c485bbbd76da53b98860a905))
* **android:** configure reproducible F-Droid builds, release signing, and Fastlane metadata ([#202](https://github.com/XOlegator/kalita/issues/202)) ([fea94c0](https://github.com/XOlegator/kalita/commit/fea94c0571df6c5cc591d7893a7fc7126a929460))
* **deps:** floor detekt's transitive guava, opentelemetry and lz4 ([#201](https://github.com/XOlegator/kalita/issues/201)) ([dcdd2d3](https://github.com/XOlegator/kalita/commit/dcdd2d3f4b9317a65003fc5218cd54596cddf924))

## [0.28.1](https://github.com/XOlegator/kalita/compare/v0.28.0...v0.28.1) (2026-12-15)


### Bug Fixes

* scoped item picker, saldo column colors, android shim, deps update ([#199](https://github.com/XOlegator/kalita/issues/199)) ([a600a3b](https://github.com/XOlegator/kalita/commit/a600a3bb661b8ce6e88565c5f113e2ead93dacf4))

## [0.28.0](https://github.com/XOlegator/kalita/compare/v0.27.0...v0.28.0) (2026-12-14)


### Features

* refine Android and desktop operation UX, calculator, and inbox ([#195](https://github.com/XOlegator/kalita/issues/195)) ([10af8db](https://github.com/XOlegator/kalita/commit/10af8dbad81b767a98c301c66399ff9d9dd2eac9))

## [0.27.0](https://github.com/XOlegator/kalita/compare/v0.26.0...v0.27.0) (2026-12-13)


### Features

* **i18n:** add multi-language GNU Gettext localization ([#193](https://github.com/XOlegator/kalita/issues/193)) ([9fbd053](https://github.com/XOlegator/kalita/commit/9fbd053067c46baa949f1c46303bc784f1fd671c))

## [0.26.0](https://github.com/XOlegator/kalita/compare/v0.25.1...v0.26.0) (2026-12-13)


### Features

* **inbox:** unify agent, receipt, and bank drafts into one inbox ([#191](https://github.com/XOlegator/kalita/issues/191)) ([af38df7](https://github.com/XOlegator/kalita/commit/af38df7887092c220b40886d3e0546ef2af7ebc3))

## [0.25.1](https://github.com/XOlegator/kalita/compare/v0.25.0...v0.25.1) (2026-12-12)


### Bug Fixes

* **receipts:** check whole receipt for duplicates and desktop UX refinements ([#189](https://github.com/XOlegator/kalita/issues/189)) ([506b9da](https://github.com/XOlegator/kalita/commit/506b9da4046daccdf1c10803960926e1bef5a7b8))

## [0.25.0](https://github.com/XOlegator/kalita/compare/v0.24.1...v0.25.0) (2026-12-12)


### Features

* **desktop:** native accent for success buttons; receipt dialog layout per the 2026-12-11 mockups ([#187](https://github.com/XOlegator/kalita/issues/187)) ([6c1eb14](https://github.com/XOlegator/kalita/commit/6c1eb14d89c875e13fb28c6e302c68a15488ff0c))

## [0.24.1](https://github.com/XOlegator/kalita/compare/v0.24.0...v0.24.1) (2026-12-10)


### Bug Fixes

* operation edit could not save a formatted amount; op update wiped unset fields; calculator backspace cleared the display ([#185](https://github.com/XOlegator/kalita/issues/185)) ([8c8cb21](https://github.com/XOlegator/kalita/commit/8c8cb2171616db7b960ea38a4ac50b8f09e586f7))


### Build System

* **release:** add missing SBOM pom checksums and run the SBOM task in CI ([#184](https://github.com/XOlegator/kalita/issues/184)) ([162012c](https://github.com/XOlegator/kalita/commit/162012c870d7633beb99f641a17f1ee18b80f898))

## [0.24.0](https://github.com/XOlegator/kalita/compare/v0.23.0...v0.24.0) (2026-12-08)


### Features

* **desktop:** operation form per the approved 15-UX mockups ([#182](https://github.com/XOlegator/kalita/issues/182)) ([1548368](https://github.com/XOlegator/kalita/commit/1548368e0b063077a129923249e586eb4109f4be))


### Build System

* **deps:** update dependencies and raise the logback security floor (issue [#26](https://github.com/XOlegator/kalita/issues/26)) ([#181](https://github.com/XOlegator/kalita/issues/181)) ([717c81e](https://github.com/XOlegator/kalita/commit/717c81ef7f13f8acc6c799884ed42f5a609fe391))

## [0.23.0](https://github.com/XOlegator/kalita/compare/v0.22.0...v0.23.0) (2026-12-06)


### Features

* **desktop:** redesign journal selection centering, date/quick filters, and modular toolbars ([#179](https://github.com/XOlegator/kalita/issues/179)) ([9a81c6e](https://github.com/XOlegator/kalita/commit/9a81c6eb355fcffc1c4f5aca2d3fbf7bd0455f0d))


### Code Refactoring

* eliminate compiler warnings and enforce strict static analysis ([#178](https://github.com/XOlegator/kalita/issues/178)) ([c449149](https://github.com/XOlegator/kalita/commit/c449149c5b6aa4861c9980c8fea4f7c8bc3e6765))

## [0.22.0](https://github.com/XOlegator/kalita/compare/v0.21.0...v0.22.0) (2026-12-05)


### Features

* **desktop:** add account closing dates and stabilize information panel ([#176](https://github.com/XOlegator/kalita/issues/176)) ([45d7a52](https://github.com/XOlegator/kalita/commit/45d7a5294bd25f3e195a606b031193ebcde3e865))

## [0.21.0](https://github.com/XOlegator/kalita/compare/v0.20.1...v0.21.0) (2026-12-03)


### Features

* **desktop:** improve inbox selection, journal layout, and balance display ([#174](https://github.com/XOlegator/kalita/issues/174)) ([4ab7ac3](https://github.com/XOlegator/kalita/commit/4ab7ac3cd22d2ecfff769c0cf462ef940da3854a))

## [0.20.1](https://github.com/XOlegator/kalita/compare/v0.20.0...v0.20.1) (2026-11-30)


### Bug Fixes

* **agent:** improve receipt review and duplicate handling ([#172](https://github.com/XOlegator/kalita/issues/172)) ([a409cbf](https://github.com/XOlegator/kalita/commit/a409cbff2a5274748039421010a68724206be8dd))

## [0.20.0](https://github.com/XOlegator/kalita/compare/v0.19.0...v0.20.0) (2026-11-29)


### Features

* **android:** redesign journal and add period totals ([#170](https://github.com/XOlegator/kalita/issues/170)) ([78a853e](https://github.com/XOlegator/kalita/commit/78a853e6304536c097be4bd0fa4fac75fc93a58b))

## [0.19.0](https://github.com/XOlegator/kalita/compare/v0.18.0...v0.19.0) (2026-11-29)


### Features

* run the duplicate control over agent drafts in the inbox ([#168](https://github.com/XOlegator/kalita/issues/168)) ([7674fbe](https://github.com/XOlegator/kalita/commit/7674fbe5bf65431a5ae70e3ab9a97d8bdb8853ff))

## [0.18.0](https://github.com/XOlegator/kalita/compare/v0.17.1...v0.18.0) (2026-11-28)


### Features

* finish the universal duplicate control ([#166](https://github.com/XOlegator/kalita/issues/166)) ([73c48f8](https://github.com/XOlegator/kalita/commit/73c48f8d9f9c732fbeaff45d17354ceb1197fc5f))

## [0.17.1](https://github.com/XOlegator/kalita/compare/v0.17.0...v0.17.1) (2026-11-25)


### Bug Fixes

* use the X-Cash budget item for transfers ([#164](https://github.com/XOlegator/kalita/issues/164)) ([a007d3d](https://github.com/XOlegator/kalita/commit/a007d3d9d420a34bcd3a4fca27c904dbcc885922))

## [0.17.0](https://github.com/XOlegator/kalita/compare/v0.16.1...v0.17.0) (2026-11-24)


### Features

* add editable receipt categorization ([#162](https://github.com/XOlegator/kalita/issues/162)) ([4f43592](https://github.com/XOlegator/kalita/commit/4f43592bc3efc4aab246820ad86fe243da17e818))

## [0.16.1](https://github.com/XOlegator/kalita/compare/v0.16.0...v0.16.1) (2026-11-23)


### Bug Fixes

* **agent:** release database lock between writes ([#160](https://github.com/XOlegator/kalita/issues/160)) ([31e09d6](https://github.com/XOlegator/kalita/commit/31e09d655086fc04ec2ce78b4e379f1f5df8aba5))

## [0.16.0](https://github.com/XOlegator/kalita/compare/v0.15.0...v0.16.0) (2026-11-22)


### Features

* improve receipt workflows and verify Serbian fiscal QR codes ([#158](https://github.com/XOlegator/kalita/issues/158)) ([dc0ef7e](https://github.com/XOlegator/kalita/commit/dc0ef7ef16b8b711ce4ef4eb3e3f9d2420dc23a8))

## [0.15.0](https://github.com/XOlegator/kalita/compare/v0.14.0...v0.15.0) (2026-11-22)


### Features

* improve bank reconciliation and Android receipt workflows ([#156](https://github.com/XOlegator/kalita/issues/156)) ([410a28a](https://github.com/XOlegator/kalita/commit/410a28abe0f4d64d2979e51c2ab943805d0f5c3d))

## [0.14.0](https://github.com/XOlegator/kalita/compare/v0.13.0...v0.14.0) (2026-11-21)


### Features

* unify bank and agent inboxes ([#154](https://github.com/XOlegator/kalita/issues/154)) ([25a576a](https://github.com/XOlegator/kalita/commit/25a576aa7070e2679b4aa48f0964e8de2a28857b))

## [0.13.0](https://github.com/XOlegator/kalita/compare/v0.12.0...v0.13.0) (2026-11-21)


### Features

* add statement categorization and manual csv mapping ([#152](https://github.com/XOlegator/kalita/issues/152)) ([ae6b4d0](https://github.com/XOlegator/kalita/commit/ae6b4d0930dcf6f041f59e84e0cae0eb88ba1e4a))

## [0.12.0](https://github.com/XOlegator/kalita/compare/v0.11.0...v0.12.0) (2026-11-15)


### Features

* exchange rates from the Bank of Russia, complete currencies, X-Cash 2.1.1.54 compatibility ([#150](https://github.com/XOlegator/kalita/issues/150)) ([18f26f7](https://github.com/XOlegator/kalita/commit/18f26f7880b7a889e2952b5984160f3d2b2288a6))

## [0.11.0](https://github.com/XOlegator/kalita/compare/v0.10.0...v0.11.0) (2026-11-15)


### Features

* CSV/OFX statement importer, Android budget tree picker and receipt photo recognition ([#148](https://github.com/XOlegator/kalita/issues/148)) ([47e10b5](https://github.com/XOlegator/kalita/commit/47e10b56d673b478807223a9ebb0d914feb28a66))


### Build System

* **deps:** update dependencies from the dashboard (issue [#26](https://github.com/XOlegator/kalita/issues/26)) ([#147](https://github.com/XOlegator/kalita/issues/147)) ([cb51498](https://github.com/XOlegator/kalita/commit/cb51498136a32086f1b334852cbb86f3e877714f))

## [0.10.0](https://github.com/XOlegator/kalita/compare/v0.9.0...v0.10.0) (2026-11-14)


### Features

* **android:** sync status line and manual sync (FR-A7), calculator and frequent items in quick entry (FR-A3) ([#145](https://github.com/XOlegator/kalita/issues/145)) ([163d653](https://github.com/XOlegator/kalita/commit/163d6532108b4872d5d847354211ca1565df9509))

## [0.9.0](https://github.com/XOlegator/kalita/compare/v0.8.0...v0.9.0) (2026-11-14)


### Features

* **android:** receipt review window; fix id lookup on files without a primary-key flag ([#143](https://github.com/XOlegator/kalita/issues/143)) ([654f0c4](https://github.com/XOlegator/kalita/commit/654f0c44bb39ff11ddfafb29c55f57d2a0752690))

## [0.8.0](https://github.com/XOlegator/kalita/compare/v0.7.0...v0.8.0) (2026-11-13)


### Features

* **agent:** add receipt review window and receipt learning layer ([#141](https://github.com/XOlegator/kalita/issues/141)) ([7fcad0d](https://github.com/XOlegator/kalita/commit/7fcad0db83898bbc8ebb5102c4be69ba3d5544a0))

## [0.7.0](https://github.com/XOlegator/kalita/compare/v0.6.1...v0.7.0) (2026-11-11)


### Features

* **plugins:** plugin host wiring, backup plugin and API Bank statement import ([#139](https://github.com/XOlegator/kalita/issues/139)) ([ef33d29](https://github.com/XOlegator/kalita/commit/ef33d29c4f7620e48d8976b3c248b5769d36de9c))

## [0.6.1](https://github.com/XOlegator/kalita/compare/v0.6.0...v0.6.1) (2026-11-10)


### Bug Fixes

* **cli:** keep kalita mcp stdout to JSON-RPC only ([#137](https://github.com/XOlegator/kalita/issues/137)) ([3691f71](https://github.com/XOlegator/kalita/commit/3691f711647cea43f705d92d7207b02725bdff33))

## [0.6.0](https://github.com/XOlegator/kalita/compare/v0.5.0...v0.6.0) (2026-11-09)


### Features

* **plugin-api:** ServiceLoader-based plugin discovery and external-jar loading ([#135](https://github.com/XOlegator/kalita/issues/135)) ([923aa4c](https://github.com/XOlegator/kalita/commit/923aa4ca03d97b1e9725d8db655267a90ce1a228))

## [0.5.0](https://github.com/XOlegator/kalita/compare/v0.4.3...v0.5.0) (2026-11-09)


### Features

* **plugin-api:** lay down the extension-point contracts ([#133](https://github.com/XOlegator/kalita/issues/133)) ([8271c20](https://github.com/XOlegator/kalita/commit/8271c2064ed8368f1a283313c3fb5312518af8ba))

## [0.4.3](https://github.com/XOlegator/kalita/compare/v0.4.2...v0.4.3) (2026-11-08)


### Bug Fixes

* **android:** run Nextcloud network calls off the main thread ([#131](https://github.com/XOlegator/kalita/issues/131)) ([bda5b18](https://github.com/XOlegator/kalita/commit/bda5b18b4f39e5084118675594ce40553257845d))

## [0.4.2](https://github.com/XOlegator/kalita/compare/v0.4.1...v0.4.2) (2026-11-08)


### Bug Fixes

* **release:** add missing okio POM checksums for cyclonedxBom ([#129](https://github.com/XOlegator/kalita/issues/129)) ([c683482](https://github.com/XOlegator/kalita/commit/c683482fb8c8ce35bc525d38052032222fd1e2e0))

## [0.4.1](https://github.com/XOlegator/kalita/compare/v0.4.0...v0.4.1) (2026-11-08)


### Bug Fixes

* **nextcloud:** SecretStore, remote-path browser, agent-connections data directory ([#127](https://github.com/XOlegator/kalita/issues/127)) ([445a30e](https://github.com/XOlegator/kalita/commit/445a30ee621f4c66520ea3e0ce51d0168c7202fd))

## [0.4.0](https://github.com/XOlegator/kalita/compare/v0.3.1...v0.4.0) (2026-11-08)


### Features

* **sync:** Nextcloud WebDAV client and Login Flow v2, verified live ([#125](https://github.com/XOlegator/kalita/issues/125)) ([eaa5d39](https://github.com/XOlegator/kalita/commit/eaa5d3994ebbdd24bf1af00cc6620a2428f5492d))

## [0.3.1](https://github.com/XOlegator/kalita/compare/v0.3.0...v0.3.1) (2026-11-08)


### Bug Fixes

* **android:** content under system bars, header overflow, and back navigation ([#123](https://github.com/XOlegator/kalita/issues/123)) ([d07820a](https://github.com/XOlegator/kalita/commit/d07820a918dd6473c521b5911f0913db4cee22e6))

## [0.3.0](https://github.com/XOlegator/kalita/compare/v0.2.0...v0.3.0) (2026-11-08)


### Features

* **android:** dictionaries screen, adaptive layout and Material You theme ([#121](https://github.com/XOlegator/kalita/issues/121)) ([ff4c6c8](https://github.com/XOlegator/kalita/commit/ff4c6c8df0c29e23033fc05b6103cf11d7415f8d))

## [0.2.0](https://github.com/XOlegator/kalita/compare/v0.1.48...v0.2.0) (2026-11-07)


### Features

* **android:** edit/copy/delete/restore operations and account balances ([#119](https://github.com/XOlegator/kalita/issues/119)) ([717dd28](https://github.com/XOlegator/kalita/commit/717dd28c5081a3574bc321cfe936b01ae4934dfb))


### Continuous Integration

* fix feat bumping patch instead of minor, gate release-worthy titles on diff paths ([#118](https://github.com/XOlegator/kalita/issues/118)) ([61b8577](https://github.com/XOlegator/kalita/commit/61b8577d5a47e133ebf04076f56b25d7fcfdf53b))

## [0.1.48](https://github.com/XOlegator/kalita/compare/v0.1.47...v0.1.48) (2026-11-07)


### Features

* **desktop:** budget item tree, quick calculator, and journal UX fixes ([#116](https://github.com/XOlegator/kalita/issues/116)) ([29ed16d](https://github.com/XOlegator/kalita/commit/29ed16d62b399e60227f4d2942721066f09cdc93))

## [0.1.47](https://github.com/XOlegator/kalita/compare/v0.1.46...v0.1.47) (2026-11-07)


### Features

* **android:** journal grouped by day with filter chips, search, and quick operation entry ([#114](https://github.com/XOlegator/kalita/issues/114)) ([6110c37](https://github.com/XOlegator/kalita/commit/6110c37189de852ebf7f51f10de1a6b987ad35d7))

## [0.1.46](https://github.com/XOlegator/kalita/compare/v0.1.45...v0.1.46) (2026-11-07)


### Bug Fixes

* **packaging:** give dh_shlibdeps -l the real absolute install path ([#112](https://github.com/XOlegator/kalita/issues/112)) ([9e06508](https://github.com/XOlegator/kalita/commit/9e065084636838da45463488b8c1e617ac5d265c))

## [0.1.45](https://github.com/XOlegator/kalita/compare/v0.1.44...v0.1.45) (2026-11-06)


### Bug Fixes

* **packaging:** revert apt-get remove in override_dh_shlibdeps, it needs root ([#110](https://github.com/XOlegator/kalita/issues/110)) ([ca34b93](https://github.com/XOlegator/kalita/commit/ca34b93056bf319bd00a0042a6c40290a467e94e))

## [0.1.44](https://github.com/XOlegator/kalita/compare/v0.1.43...v0.1.44) (2026-11-06)


### Bug Fixes

* **build:** add missing POM checksums for the CLI's dependency subtree ([#108](https://github.com/XOlegator/kalita/issues/108)) ([dfb343d](https://github.com/XOlegator/kalita/commit/dfb343d2594c9ea6ac3aca82011f64eab8abcf6c))

## [0.1.43](https://github.com/XOlegator/kalita/compare/v0.1.42...v0.1.43) (2026-11-05)


### Features

* **desktop:** About version/author; fix CLI, column, noble build ([#106](https://github.com/XOlegator/kalita/issues/106)) ([2394ea0](https://github.com/XOlegator/kalita/commit/2394ea05d16ec38a2b375850d4223af807f8b154))

## [0.1.42](https://github.com/XOlegator/kalita/compare/v0.1.41...v0.1.42) (2026-11-04)


### Features

* **android:** export the local database via SAF, reopen it on launch ([#104](https://github.com/XOlegator/kalita/issues/104)) ([25b2127](https://github.com/XOlegator/kalita/commit/25b2127156d117b9fcc1daada3085d73a3f96aea))

## [0.1.41](https://github.com/XOlegator/kalita/compare/v0.1.40...v0.1.41) (2026-11-04)


### Features

* **android:** first real screen — open a local .mdb and show the journal ([#102](https://github.com/XOlegator/kalita/issues/102)) ([a798279](https://github.com/XOlegator/kalita/commit/a798279c23b2e175695d3d89792235acb9aee1ce))


### Continuous Integration

* **packaging:** mirror libwayland-dev into ppa-build.yml's own Build-Depends list ([#101](https://github.com/XOlegator/kalita/issues/101)) ([062b422](https://github.com/XOlegator/kalita/commit/062b4220dd75588359e06bbddce69e7f01fbfbab))

## [0.1.40](https://github.com/XOlegator/kalita/compare/v0.1.39...v0.1.40) (2026-11-04)


### Bug Fixes

* **packaging:** add libwayland-dev to .deb Build-Depends for noble ([#99](https://github.com/XOlegator/kalita/issues/99)) ([91c96dc](https://github.com/XOlegator/kalita/commit/91c96dc81770f580ab5034f9a794c527a0c5ba21))

## [0.1.39](https://github.com/XOlegator/kalita/compare/v0.1.38...v0.1.39) (2026-11-04)


### Features

* **packaging,agents:** AppCDS base archive + Claude Code plugin ([#97](https://github.com/XOlegator/kalita/issues/97)) ([d103764](https://github.com/XOlegator/kalita/commit/d1037648f16bc5592c84ea2edd97e8db6b03ddb5))

## [0.1.38](https://github.com/XOlegator/kalita/compare/v0.1.37...v0.1.38) (2026-11-04)


### Features

* **android,ci,packaging:** learning Android APK, user guide, agent artifacts + attestations ([#95](https://github.com/XOlegator/kalita/issues/95)) ([fa979ed](https://github.com/XOlegator/kalita/commit/fa979ed48992b84ec697d3812a12a28ac3ea1ef9))

## [0.1.37](https://github.com/XOlegator/kalita/compare/v0.1.36...v0.1.37) (2026-11-04)


### Bug Fixes

* **build-logic:** raise jackson-core/jackson-databind security floor to 2.22.4 ([#93](https://github.com/XOlegator/kalita/issues/93)) ([5be7cb8](https://github.com/XOlegator/kalita/commit/5be7cb8f27d98c5ada4e82aebefcc510b7efbf27))

## [0.1.36](https://github.com/XOlegator/kalita/compare/v0.1.35...v0.1.36) (2026-11-04)


### Features

* **ci,packaging:** build and attach Linux/Windows release artifacts ([#91](https://github.com/XOlegator/kalita/issues/91)) ([60d6a47](https://github.com/XOlegator/kalita/commit/60d6a4759d1a90381063b96f21bf34e0d750b2f3))

## [0.1.35](https://github.com/XOlegator/kalita/compare/v0.1.34...v0.1.35) (2026-11-04)


### Features

* **agent-api,cli:** elicitation-based confirmation for add_operations writes ([#89](https://github.com/XOlegator/kalita/issues/89)) ([377501b](https://github.com/XOlegator/kalita/commit/377501be2bbee24f0b9ef888c99cfc19bde3958f))

## [0.1.34](https://github.com/XOlegator/kalita/compare/v0.1.33...v0.1.34) (2026-11-02)


### Bug Fixes

* **desktop:** bundle Qt's Wayland client plugin and enable native JVM access ([#87](https://github.com/XOlegator/kalita/issues/87)) ([0024af8](https://github.com/XOlegator/kalita/commit/0024af84511df7fb181a4b58173f382682f98879))


### Build System

* **deps:** raise vulnerable guava transitive dependency to 33.7.2-jre ([#86](https://github.com/XOlegator/kalita/issues/86)) ([8e71640](https://github.com/XOlegator/kalita/commit/8e7164095dd691d8a8d59866821cb9cf22a62b81))

## [0.1.33](https://github.com/XOlegator/kalita/compare/v0.1.32...v0.1.33) (2026-11-02)


### Bug Fixes

* **ci:** use dh_shlibdeps --ignore-missing-info instead of ineffective -x ([#84](https://github.com/XOlegator/kalita/issues/84)) ([fa7f4b4](https://github.com/XOlegator/kalita/commit/fa7f4b4756cd5602d33b51a7805e5f58f6043efb))

## [0.1.32](https://github.com/XOlegator/kalita/compare/v0.1.31...v0.1.32) (2026-11-02)


### Bug Fixes

* **ci:** exclude libqt6gui6 from dh_shlibdeps for the private XcbQpa lib ([#82](https://github.com/XOlegator/kalita/issues/82)) ([7d6c649](https://github.com/XOlegator/kalita/commit/7d6c6496b27c68a931c0aeaf7d0a98b433feceb7))

## [0.1.31](https://github.com/XOlegator/kalita/compare/v0.1.30...v0.1.31) (2026-11-02)


### Bug Fixes

* **ci:** add missing shlibdeps Build-Depends and PPA upload race delay ([#79](https://github.com/XOlegator/kalita/issues/79)) ([53ce049](https://github.com/XOlegator/kalita/commit/53ce049c49608acfbc25e410df4739d492bef191))


### Tests

* **android:** surface the real error when scenario82's device-side copy fails ([#81](https://github.com/XOlegator/kalita/issues/81)) ([8401c53](https://github.com/XOlegator/kalita/commit/8401c531e5f8a050d9afdae151b6b0ffe2c8f38c))

## [0.1.30](https://github.com/XOlegator/kalita/compare/v0.1.29...v0.1.30) (2026-11-01)


### Bug Fixes

* **ci:** install libasound2-dev on the GH Actions runner for dpkg-buildpackage -S ([#77](https://github.com/XOlegator/kalita/issues/77)) ([f80efb5](https://github.com/XOlegator/kalita/commit/f80efb5f9316f8587ef8dd53e39a1f6c67e9a58b))

## [0.1.29](https://github.com/XOlegator/kalita/compare/v0.1.28...v0.1.29) (2026-11-01)


### Bug Fixes

* **ci:** add qt6-base-dev to Build-Depends so dh_shlibdeps can resolve ([#75](https://github.com/XOlegator/kalita/issues/75)) ([3380b72](https://github.com/XOlegator/kalita/commit/3380b72cf5e9ec2fd82e9b5f566aedb498d7df32))

## [0.1.28](https://github.com/XOlegator/kalita/compare/v0.1.27...v0.1.28) (2026-11-01)


### Bug Fixes

* **ci:** stop base64-decoding LAUNCHPAD_GPG_PRIVATE_KEY before import ([#73](https://github.com/XOlegator/kalita/issues/73)) ([01d36f2](https://github.com/XOlegator/kalita/commit/01d36f235769b6b4281aff2f5dd2c7ef769af4dc))

## [0.1.27](https://github.com/XOlegator/kalita/compare/v0.1.26...v0.1.27) (2026-11-01)


### Bug Fixes

* **ci:** install build-essential and libdistro-info-perl in ppa-build ([#71](https://github.com/XOlegator/kalita/issues/71)) ([936f723](https://github.com/XOlegator/kalita/commit/936f7237ac63c06b1619db3eeb9e9d7cf7580589))
* **ci:** override lintian's source-is-missing for bundled Qt/JRE binaries ([#72](https://github.com/XOlegator/kalita/issues/72)) ([87a02db](https://github.com/XOlegator/kalita/commit/87a02db6567123c813fb23f98386fdd75bd0444a))
* **ci:** use linux_gcc_64 arch id for aqt install-qt in ppa-build ([#69](https://github.com/XOlegator/kalita/issues/69)) ([aa4cd01](https://github.com/XOlegator/kalita/commit/aa4cd01edea43f78608c112b88219a33b7a24a2b))

## [0.1.26](https://github.com/XOlegator/kalita/compare/v0.1.25...v0.1.26) (2026-11-01)


### Features

* **desktop:** .deb packaging for the xolegator/packages PPA ([#67](https://github.com/XOlegator/kalita/issues/67)) ([c131481](https://github.com/XOlegator/kalita/commit/c1314819d21f212b6482394249ab77dc81c4f296))

## [0.1.25](https://github.com/XOlegator/kalita/compare/v0.1.24...v0.1.25) (2026-11-01)


### Features

* **agent-api,cli:** MCP Resources and Prompts for kalita mcp ([#64](https://github.com/XOlegator/kalita/issues/64)) ([a66cca2](https://github.com/XOlegator/kalita/commit/a66cca2cb840696e3a190b7c9a740f97f48198d9))

## [0.1.24](https://github.com/XOlegator/kalita/compare/v0.1.23...v0.1.24) (2026-11-01)


### Bug Fixes

* **deps:** update okhttp, kotlinx-coroutines, AGP and MCP Kotlin SDK ([#63](https://github.com/XOlegator/kalita/issues/63)) ([462bcfa](https://github.com/XOlegator/kalita/commit/462bcfa474c0f5ed9e64a3fbcaf70cf53ac85aea))

## [0.1.23](https://github.com/XOlegator/kalita/compare/v0.1.22...v0.1.23) (2026-10-26)


### Features

* **agent-api,cli:** add undo_changes, the last §12.13 agent tool ([#59](https://github.com/XOlegator/kalita/issues/59)) ([aa3dc23](https://github.com/XOlegator/kalita/commit/aa3dc23c266f2d44fdf07b6f47db10833a634a5c))

## [0.1.22](https://github.com/XOlegator/kalita/compare/v0.1.21...v0.1.22) (2026-10-25)


### Features

* **agent-api,desktop,cli:** agent connection settings (mode, limits) ([#57](https://github.com/XOlegator/kalita/issues/57)) ([8372340](https://github.com/XOlegator/kalita/commit/83723402bfdb46c23eefb58a608f91e912c4b030))

## [0.1.21](https://github.com/XOlegator/kalita/compare/v0.1.20...v0.1.21) (2026-10-25)


### Features

* **storage-local,agent-api,desktop:** local socket channel to a running desktop instance ([#55](https://github.com/XOlegator/kalita/issues/55)) ([bcf0938](https://github.com/XOlegator/kalita/commit/bcf0938a27d77f132629ffae461ebccacab311c9))

## [0.1.20](https://github.com/XOlegator/kalita/compare/v0.1.19...v0.1.20) (2026-10-25)


### Features

* **agent-api:** write-mode-only agent tools — update/delete/restore operation, add dictionary item ([#53](https://github.com/XOlegator/kalita/issues/53)) ([e6d1b3a](https://github.com/XOlegator/kalita/commit/e6d1b3a6eaa929445e3e80b15743c399f845f246))

## [0.1.19](https://github.com/XOlegator/kalita/compare/v0.1.18...v0.1.19) (2026-10-24)


### Features

* **app-cli:** add kalita mcp — stdio MCP server over agent-api tools ([#51](https://github.com/XOlegator/kalita/issues/51)) ([7baebf1](https://github.com/XOlegator/kalita/commit/7baebf14b8cb199e59085c0c17e5c87f8c6bdadf))

## [0.1.18](https://github.com/XOlegator/kalita/compare/v0.1.17...v0.1.18) (2026-10-24)


### Features

* **desktop:** panels and layout — information panel, column pinning, named views (stage 7) ([#49](https://github.com/XOlegator/kalita/issues/49)) ([a2883b8](https://github.com/XOlegator/kalita/commit/a2883b84356169dd239d8e6f86645a6a94636dfd))

## [0.1.17](https://github.com/XOlegator/kalita/compare/v0.1.16...v0.1.17) (2026-10-24)


### Features

* **desktop:** multi-sort, filter panel, quick filter, search, and saved filters (stage 6) ([#47](https://github.com/XOlegator/kalita/issues/47)) ([3a83db2](https://github.com/XOlegator/kalita/commit/3a83db2fa916388933aff5c4cebca69c4b8ff959))

## [0.1.16](https://github.com/XOlegator/kalita/compare/v0.1.15...v0.1.16) (2026-10-23)


### Features

* **desktop:** income/expense journal grid, operation form, and dock panels (stage 5) ([#45](https://github.com/XOlegator/kalita/issues/45)) ([d6bc4f8](https://github.com/XOlegator/kalita/commit/d6bc4f8faf07f46b9de9a1fad2e0604262b156c3))

## [0.1.15](https://github.com/XOlegator/kalita/compare/v0.1.14...v0.1.15) (2026-10-23)


### Features

* **desktop:** dictionary browsers, rate panel, and CRUD operations (stage 4) ([#43](https://github.com/XOlegator/kalita/issues/43)) ([7820b8a](https://github.com/XOlegator/kalita/commit/7820b8abb264fd25aba7bc88c1bf9e36682638b7))

## [0.1.14](https://github.com/XOlegator/kalita/compare/v0.1.13...v0.1.14) (2026-10-23)


### Features

* **desktop:** application shell — AppSettings, AppController, MainWindow (stage 3) ([#41](https://github.com/XOlegator/kalita/issues/41)) ([c31987c](https://github.com/XOlegator/kalita/commit/c31987c7f105b224ffa03a9253b2eb88002ec4d7))

## [0.1.13](https://github.com/XOlegator/kalita/compare/v0.1.12...v0.1.13) (2026-10-22)


### Features

* **core:** AuditStamp, ChangeSetBuilder, form rules, and presentation (stage 2) ([#39](https://github.com/XOlegator/kalita/issues/39)) ([f723330](https://github.com/XOlegator/kalita/commit/f723330c186f32c2fd57cfb8b54dee9be21ca5b4))

## [0.1.12](https://github.com/XOlegator/kalita/compare/v0.1.11...v0.1.12) (2026-10-22)


### Features

* **core:** budget tree mutations — move up/down, reparent, root protection (stage 2) ([#37](https://github.com/XOlegator/kalita/issues/37)) ([b7fa50f](https://github.com/XOlegator/kalita/commit/b7fa50fe459f24d5a189111e178d216b054c1faf))

## [0.1.11](https://github.com/XOlegator/kalita/compare/v0.1.10...v0.1.11) (2026-10-22)


### Features

* **core:** journal query with serializable filter and multi-sort (stage 2) ([#35](https://github.com/XOlegator/kalita/issues/35)) ([92ffef4](https://github.com/XOlegator/kalita/commit/92ffef45798ccbce6351ded46e873a48f4106a3d))

## [0.1.10](https://github.com/XOlegator/kalita/compare/v0.1.9...v0.1.10) (2026-10-20)


### Bug Fixes

* **deps:** update Jackcess, kotlinx.serialization, kotest, Gradle, and build-tool floors ([#33](https://github.com/XOlegator/kalita/issues/33)) ([636681e](https://github.com/XOlegator/kalita/commit/636681ee89c72397c42062395c6e185105b2ca6e))

## [0.1.9](https://github.com/XOlegator/kalita/compare/v0.1.8...v0.1.9) (2026-10-20)


### Features

* **core:** domain entities, exchange rates, journal columns and balances (stage 2) ([#31](https://github.com/XOlegator/kalita/issues/31)) ([4e60007](https://github.com/XOlegator/kalita/commit/4e60007413039146b7f99911383a96c468cdcae3))

## [0.1.8](https://github.com/XOlegator/kalita/compare/v0.1.7...v0.1.8) (2026-10-18)


### Features

* **storage:** build-time switch to the upstream Jackcess line (stage 1) ([#27](https://github.com/XOlegator/kalita/issues/27)) ([0b48cb5](https://github.com/XOlegator/kalita/commit/0b48cb585b71328eb56d66668c91d07a8c9ade76))

## [0.1.7](https://github.com/XOlegator/kalita/compare/v0.1.6...v0.1.7) (2026-10-13)


### Features

* **storage:** storage session, dev CLI and property-based tests (stage 1) ([#24](https://github.com/XOlegator/kalita/issues/24)) ([9d6e502](https://github.com/XOlegator/kalita/commit/9d6e5028c1941ef4bd6ab86a26cfad990aded918))


### Build System

* raise vulnerable build-tool dependencies of AGP and Android Lint ([#23](https://github.com/XOlegator/kalita/issues/23)) ([e4f7fbf](https://github.com/XOlegator/kalita/commit/e4f7fbfce1dd1b928992c03f77d608a08036218a))

## [0.1.6](https://github.com/XOlegator/kalita/compare/v0.1.5...v0.1.6) (2026-10-12)


### Features

* **storage:** change sets, atomic commit, local lock/backup/history (stage 1) ([#21](https://github.com/XOlegator/kalita/issues/21)) ([5d7852f](https://github.com/XOlegator/kalita/commit/5d7852f255ed32f17ffe6ae9a05ee1a642cd41af))

## [0.1.5](https://github.com/XOlegator/kalita/compare/v0.1.4...v0.1.5) (2026-10-11)


### Features

* Jackcess-on-Android write scenario + Jet oracle cross-check (stage 0.4) ([#19](https://github.com/XOlegator/kalita/issues/19)) ([97f0a89](https://github.com/XOlegator/kalita/commit/97f0a89222757092197a5204c1117faed6523fb7))

## [0.1.4](https://github.com/XOlegator/kalita/compare/v0.1.3...v0.1.4) (2026-10-11)


### Features

* jpackage MSI and AppImage installer PoC (stage 0.3) ([#17](https://github.com/XOlegator/kalita/issues/17)) ([562636f](https://github.com/XOlegator/kalita/commit/562636f1456de43e54ae7eabbfdac3144b9adc3e))


### Continuous Integration

* gate release-please on actual feat/fix/breaking commits ([#15](https://github.com/XOlegator/kalita/issues/15)) ([b73ef6c](https://github.com/XOlegator/kalita/commit/b73ef6c326835f8bd36330ca3dff9031f068de97))


### Chores

* add repo governance templates (stage 0.5) ([#16](https://github.com/XOlegator/kalita/issues/16)) ([9d058f6](https://github.com/XOlegator/kalita/commit/9d058f630acfe14536faf6751f43a442dbf56629))

## [0.1.3](https://github.com/XOlegator/kalita/compare/v0.1.2...v0.1.3) (2026-10-11)


### Documentation

* add ADR-0001..0008 ([#13](https://github.com/XOlegator/kalita/issues/13)) ([f8bee48](https://github.com/XOlegator/kalita/commit/f8bee48131186b13b5636239f9b635bc2b40f70e))


### Chores

* add REUSE/SPDX compliance (stage 0.5) ([#12](https://github.com/XOlegator/kalita/issues/12)) ([3ef7464](https://github.com/XOlegator/kalita/commit/3ef746421ea7585964b9c642a140afd084db4449))
* remove X-Cash screenshots from research tools ([#11](https://github.com/XOlegator/kalita/issues/11)) ([99be525](https://github.com/XOlegator/kalita/commit/99be5259bc45f63bffc899e00f0d7e34794f1cf5))

## [0.1.2](https://github.com/XOlegator/kalita/compare/v0.1.1...v0.1.2) (2026-10-11)


### Features

* add QtJambi desktop window reading storage-mdb (stage 0.2) ([#9](https://github.com/XOlegator/kalita/issues/9)) ([b61e24b](https://github.com/XOlegator/kalita/commit/b61e24bebea974bb068b15b43611be6af5ebfd72))

## [0.1.1](https://github.com/XOlegator/kalita/compare/v0.1.0...v0.1.1) (2026-10-11)


### Features

* scaffold Gradle multi-module project (stage 0.1) ([#7](https://github.com/XOlegator/kalita/issues/7)) ([96fdaad](https://github.com/XOlegator/kalita/commit/96fdaad8add9cfc86e7d983c9f677ca14ca534aa))

## 0.1.0 (2026-10-11)


### Continuous Integration

* use RELEASE_PLEASE_TOKEN PAT for release-please PR creation ([#3](https://github.com/XOlegator/kalita/issues/3)) ([3df3804](https://github.com/XOlegator/kalita/commit/3df38046821648acb95fec6f5c1ed78d076d2c8a))


### Chores

* **release:** keep releases on 0.x versioning pre-1.0 ([#5](https://github.com/XOlegator/kalita/issues/5)) ([a6e7307](https://github.com/XOlegator/kalita/commit/a6e73079ca02c072f315e0f15a03aceb0239686b))
* **release:** pin first release to 0.1.0 ([#6](https://github.com/XOlegator/kalita/issues/6)) ([669c8a5](https://github.com/XOlegator/kalita/commit/669c8a56acaf91065f4bf1c58e4bba59af3bcd0a))
* **research:** drop old yCash name from QtJambi prototype window title ([#2](https://github.com/XOlegator/kalita/issues/2)) ([4ac121d](https://github.com/XOlegator/kalita/commit/4ac121d9c09c0737b6b637a44e72cba5e5cf59d7))
* set up PR-only workflow, release automation, and changelog rules ([#1](https://github.com/XOlegator/kalita/issues/1)) ([816c07d](https://github.com/XOlegator/kalita/commit/816c07dcc01ad8dc00f4500847e06bf4ceee1cfe))

## Changelog

All notable changes to this project are tracked here by release automation
(release-please). See [docs/releasing.md](docs/releasing.md) for how versions,
releases, and this file are generated.
