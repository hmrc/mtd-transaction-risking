import sbt._

object AppDependencies {

  private val bootstrapVersion = "10.10.0"
  private val hmrcMongoVersion = "2.15.0"

  val compile: Seq[ModuleID] = Seq(
    "uk.gov.hmrc.mongo" %% "hmrc-mongo-work-item-repo-play-30" % hmrcMongoVersion,
    "uk.gov.hmrc"       %% "bootstrap-backend-play-30"         % bootstrapVersion,
    "uk.gov.hmrc"       %% "crypto-json-play-30"               % "9.0.0",
    "org.typelevel"     %% "cats-core"                         % "2.13.0"
  )

  val test: Seq[ModuleID] = Seq(
    "uk.gov.hmrc"            %% "bootstrap-test-play-30"  % bootstrapVersion % Test,
    "uk.gov.hmrc.mongo"      %% "hmrc-mongo-test-play-30" % hmrcMongoVersion % Test,
    "org.playframework"      %% "play-test"               % "3.0.12"          % Test,
    "com.vladsch.flexmark"   %  "flexmark-all"            % "0.64.8"         % Test,
    "org.scalamock"          %% "scalamock"               % "7.5.5"          % Test,
    "org.scalacheck"         %% "scalacheck"              % "1.19.0"         % Test,
    "org.scalatestplus.play" %% "scalatestplus-play"      % "7.0.2"          % Test,
  )

  val it: Seq[ModuleID] = compile
}
