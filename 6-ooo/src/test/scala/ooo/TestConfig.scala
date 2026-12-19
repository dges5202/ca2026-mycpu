// SPDX-License-Identifier: MIT
package ooo

import ooo.config.CoreConfig

/** The configuration the specs run on: `SPEC_CONFIG=Window sbt test` picks another of `CoreConfig.named` than `RsdMatched`.
  * Specs that check RSD's exact cycle counts may fail on the others.
  */
object TestConfig {
  val base: CoreConfig = CoreConfig.named(sys.env.getOrElse("SPEC_CONFIG", "RsdMatched"))
}
