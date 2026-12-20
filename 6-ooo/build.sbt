// CA2026 OoO MyCPU term project — root sbt (ADR-0001 / D-025)
ThisBuild / scalaVersion := "2.13.18"
ThisBuild / version      := "0.1.0"
ThisBuild / organization := "tw.edu.ncku.ca2026"

val chiselVersion = "7.16.0"

lazy val chiselSettings = Seq(
  libraryDependencies ++= Seq(
    "org.chipsalliance" %% "chisel"    % chiselVersion,
    "org.scalatest"     %% "scalatest" % "3.2.19" % Test
  ),
  addCompilerPlugin("org.chipsalliance" % "chisel-plugin" % chiselVersion cross CrossVersion.full),
  scalacOptions ++= Seq(
    "-deprecation",
    "-feature",
    "-language:reflectiveCalls",
    "-Xfatal-warnings"
  )
)

lazy val root = (project in file("."))
  .settings(chiselSettings)
  .settings(
    name := "ca2026-ooo-mycpu",
    // Lab 3 seeds under vendor/ are reference only until adapted; do not compile as-is
    // (they need mycpu.* packages / MemPort / etc.).
    Compile / unmanagedSourceDirectories := Seq(baseDirectory.value / "src" / "main" / "scala"),
    Test / unmanagedSourceDirectories    := Seq(baseDirectory.value / "src" / "test" / "scala"),
    Test / parallelExecution             := false,
    Test / fork                          := true,
    Test / envVars += "OBJCACHE" -> ""
  )

// Lab 3's golden model, for scripts/golden-cosim.sh: compiled against the classes of Lab 3 ($LAB3), which is not changed.
lazy val golden = (project in file("tools/golden"))
  .settings(chiselSettings)
  .settings(
    Compile / unmanagedJars ++= {
      val lab3 = file(sys.env.getOrElse("LAB3", "../ca2026-mycpu"))
      Seq("bootcamp", "common", "1-single-cycle", "2-rv32im", "3-csr-trap")
        .map(d => Attributed.blank((lab3 / d / "target" / "scala-2.13" / "classes").getAbsoluteFile))
    }
  )
