package cozy.launcher

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, InvalidPathException, Path}
import java.util.Locale
import scala.sys.process.*
import scala.util.Try
import org.goldenport.launcher.{LauncherDevInvoker => CoreLauncherDevInvoker}

/*
 * @since   Jun.  9, 2026
 *  version Jun. 27, 2026
 *  version Aug. 30, 2026
 *  version Sep. 27, 2026
 *  version Oct. 25, 2026
 * @version Nov. 19, 2026
 * @author  ASAMI, Tomoharu
 */
trait CozyRuntimeResolver {
  def resolveVersion(version: String, config: LauncherConfig, paths: LauncherPaths): String =
    version

  def resolve(version: String, config: LauncherConfig, paths: LauncherPaths): Vector[Path]
}

final class CoursierCozyRuntimeResolver(
  coursiercommand: String = sys.env.getOrElse("COZY_COURSIER_COMMAND", "cs")
) extends CozyRuntimeResolver {
  override def resolveVersion(version: String, config: LauncherConfig, paths: LauncherPaths): String =
    _catalog_version(version, config, paths) match {
      case Some(v) =>
        v.warnIfDeprecated()
        v.version
      case None =>
        _fallback_version(version, config)
    }

  def resolve(version: String, config: LauncherConfig, paths: LauncherPaths): Vector[Path] = {
    val catalog = RuntimeCatalogStore(paths).loadOrRefresh(config)
    val catalogversion = _catalog_version(version, config, paths, catalog)
    val concreteversion =
      catalogversion match {
        case Some(v) =>
          v.warnIfDeprecated()
          v.version
        case None =>
          _fallback_version(version, config)
      }
    val platform = JavaFxPlatform.resolve(
      config.javafxPlatform,
      sys.props.getOrElse("os.name", ""),
      sys.props.getOrElse("os.arch", "")
    )
    val metadata = paths.runtimeRoot.resolve(concreteversion).resolve(s"classpath-$platform.txt")
    if (Files.isRegularFile(metadata) && !_is_mutable_runtime_version(concreteversion)) {
      _read_classpath(metadata)
    } else {
      Files.createDirectories(metadata.getParent)
      Files.createDirectories(paths.coursierCache)
      val effectiveconfig = catalog.map(config.withCatalog).getOrElse(config)
      val repositories = (effectiveconfig.coursierRepositories ++ effectiveconfig.mavenRepositories).distinct.flatMap(r => Vector("-r", r))
      val module = catalogversion.map(_.moduleCoordinate).getOrElse(s"org.simplemodeling:cozy_2.12:$concreteversion")
      val command =
        Vector(coursiercommand, "fetch", "--classpath", "--cache", paths.coursierCache.toString,
          "--force-pom-property", s"javafx.platform=$platform") ++
          repositories ++
          Vector(module)
      val out = new StringBuilder
      val err = new StringBuilder
      val code = Process(command).!(ProcessLogger(out append _, err append _))
      if (code != 0) {
        throw CozyException(
          s"failed to resolve Cozy runtime $concreteversion with Coursier: ${err.toString.trim}",
          2
        )
      }
      val classpath = out.toString.trim
      if (classpath.isEmpty)
        throw CozyException(s"Coursier returned an empty classpath for Cozy runtime $concreteversion", 2)
      Files.writeString(metadata, classpath + "\n", StandardCharsets.UTF_8)
      _classpath_to_paths(classpath)
    }
  }

  private def _catalog_version(
    version: String,
    config: LauncherConfig,
    paths: LauncherPaths
  ): Option[RuntimeCatalogVersion] =
    _catalog_version(version, config, paths, RuntimeCatalogStore(paths).loadOrRefresh(config))

  private def _catalog_version(
    version: String,
    config: LauncherConfig,
    paths: LauncherPaths,
    catalog: Option[RuntimeCatalog]
  ): Option[RuntimeCatalogVersion] =
    catalog.flatMap { c =>
      Try(c.resolve(version)).toOption.orElse {
        if (_is_dynamic_runtime_selector(version))
          Some(c.resolve(version))
        else
          None
      }
    }

  private def _fallback_version(version: String, config: LauncherConfig): String =
    version match {
      case "latest" | "latest-stable" | "latest.release" =>
        _latest_release(config)
      case "latest-snapshot" =>
        _latest_snapshot(config)
      case "newest" =>
        _newest(config)
      case "recommended" =>
        throw CozyException("failed to resolve recommended Cozy runtime version from runtime catalog")
      case x =>
        x
    }

  private def _is_dynamic_runtime_selector(selector: String): Boolean =
    selector match {
      case "recommended" | "latest" | "latest-stable" | "latest.release" | "latest-snapshot" | "newest" => true
      case _ => false
    }

  private def _is_mutable_runtime_version(version: String): Boolean =
    version.endsWith("-SNAPSHOT")

  private def _newest(config: LauncherConfig): String =
    config.mavenRepositories.iterator.flatMap(_metadata_versions).nextOption()
      .getOrElse(throw CozyException("failed to resolve newest Cozy runtime version from Maven repositories"))

  private def _latest_release(config: LauncherConfig): String =
    config.mavenRepositories.iterator.flatMap(_metadata_versions).find(!_.endsWith("-SNAPSHOT"))
      .getOrElse(throw CozyException("failed to resolve latest Cozy runtime version from Maven repositories"))

  private def _latest_snapshot(config: LauncherConfig): String =
    config.mavenRepositories.iterator.flatMap(_metadata_versions).find(_.endsWith("-SNAPSHOT"))
      .getOrElse(throw CozyException("failed to resolve latest snapshot Cozy runtime version from Maven repositories"))

  private def _metadata_versions(repository: String): Vector[String] = {
    val url = _join(repository, "org", "simplemodeling", "cozy_2.12", "maven-metadata.xml")
    try {
      val connection = java.net.URI.create(url).toURL.openConnection()
      connection.setConnectTimeout(2000)
      connection.setReadTimeout(5000)
      val text = scala.util.Using.resource(scala.io.Source.fromInputStream(connection.getInputStream, "UTF-8"))(_.mkString)
      val latest = _first_tag(text, "latest").orElse(_first_tag(text, "release")).toVector
      val versions = "<version>([^<]+)</version>".r.findAllMatchIn(text).map(_.group(1).trim).filter(_.nonEmpty).toVector.reverse
      (latest ++ versions).distinct
    } catch {
      case _: Throwable => Vector.empty
    }
  }

  private def _read_classpath(path: Path): Vector[Path] =
    _classpath_to_paths(Files.readString(path, StandardCharsets.UTF_8).trim)

  private def _classpath_to_paths(value: String): Vector[Path] =
    value.split(File.pathSeparator).toVector.map(_.trim).filter(_.nonEmpty).map(Path.of(_))

  private def _join(parts: String*): String =
    parts.toVector.zipWithIndex.map { case (p, idx) =>
      if (idx == 0) p.reverse.dropWhile(_ == '/').reverse
      else p.dropWhile(_ == '/').reverse.dropWhile(_ == '/').reverse
    }.mkString("/")

  private def _first_tag(text: String, tag: String): Option[String] =
    s"<$tag>([^<]+)</$tag>".r.findFirstMatchIn(text).map(_.group(1).trim).filter(_.nonEmpty)
}

private[launcher] object JavaFxPlatform {
  private val _supported = Set("linux", "linux-aarch64", "mac", "mac-aarch64", "win", "win-x86")

  def resolve(overrideValue: Option[String], osName: String, osArch: String): String = overrideValue match {
    case Some(value) if _supported(value) => value
    case Some(value) =>
      throw CozyException(s"invalid COZY_JAVAFX_PLATFORM '$value'. Supported values: ${_supported.toVector.sorted.mkString(", ")}", 2)
    case None =>
      val os = osName.toLowerCase(Locale.ROOT)
      val family =
        if (os.startsWith("mac") || os == "darwin") "mac"
        else if (os.startsWith("windows")) "win"
        else os
      (family, osArch.toLowerCase(Locale.ROOT)) match {
        case ("mac" | "linux" | "win", "amd64" | "x86_64") => family
        case ("mac" | "linux", "aarch64" | "arm64") => s"$family-aarch64"
        case ("win", "x86" | "i386" | "i686") => "win-x86"
        case _ =>
          throw CozyException(s"unsupported JavaFX host: $osName ($osArch). Set COZY_JAVAFX_PLATFORM to a supported classifier.", 2)
      }
  }
}

class CozyInvoker {
  def invoke(classpath: Vector[Path], args: Vector[String]): Int = {
    val urls = classpath.map(_.toUri.toURL).toArray
    val parent = ClassLoader.getPlatformClassLoader
    val loader = new java.net.URLClassLoader(urls, parent)
    val old = Thread.currentThread().getContextClassLoader
    val oldclasspath = sys.props.get("java.class.path")
    try {
      Thread.currentThread().setContextClassLoader(loader)
      sys.props.update("java.class.path", classpath.map(_.toString).mkString(java.io.File.pathSeparator))
      val mainclass = Class.forName("cozy.Cozy", true, loader)
      val main = mainclass.getMethod("main", classOf[Array[String]])
      main.invoke(null, args.toArray)
      0
    } catch {
      case e: java.lang.reflect.InvocationTargetException =>
        throw Option(e.getCause).getOrElse(e)
    } finally {
      oldclasspath match {
        case Some(value) => sys.props.update("java.class.path", value)
        case None => sys.props.remove("java.class.path")
      }
      Thread.currentThread().setContextClassLoader(old)
      loader.close()
    }
  }
}

object CozyInvoker {
  def apply(): CozyInvoker =
    new CozyInvoker()
}

private[launcher] object DevelopmentClasspath {
  def classpathFile(project: Path): Path =
    project.resolve("target").resolve("cozy.d").resolve("runtime-classpath.txt")

  def classpath(project: Path): Vector[Path] = {
    val file = classpathFile(project)
    if (!Files.isRegularFile(file) || Files.size(file) == 0L)
      throw CozyException(s"development classpath missing: ${file}. Run cozyExportRuntimeClasspath in ${project} before invoking cozy.", 2)
    val text = Files.readString(file, StandardCharsets.UTF_8).trim
    val entries = _classpath_to_paths(text)
    if (entries.isEmpty)
      throw CozyException(s"Runtime / fullClasspath was empty for ${project}", 2)
    entries.foreach { entry =>
      if (!(Files.isRegularFile(entry) || Files.isDirectory(entry)) || !Files.isReadable(entry))
        throw CozyException(s"development classpath entry unavailable: ${entry}. Run cozyExportRuntimeClasspath in ${project} before invoking cozy.", 2)
    }
    entries
  }

  def classpathString(project: Path): String =
    classpath(project).map(_.toString).mkString(File.pathSeparator)

  private def _classpath_to_paths(value: String): Vector[Path] =
    if (value.isEmpty) Vector.empty
    else value.split(File.pathSeparator, -1).toVector.map { entry =>
      if (entry.trim.isEmpty)
        throw CozyException("development classpath contains an empty entry", 2)
      try Path.of(entry.trim)
      catch {
        case _: InvalidPathException =>
          throw CozyException("development classpath contains an invalid path", 2)
      }
    }
}

trait LauncherDevInvoker {
  def invoke(devdir: Path, args: Vector[String]): Int
}

object LauncherDevInvoker {
  object System extends LauncherDevInvoker {
    def invoke(devdir: Path, args: Vector[String]): Int = {
      if (!Files.isDirectory(devdir) || !Files.isRegularFile(devdir.resolve("build.sbt")))
        throw CozyException(s"cozy launcher development directory not found: ${devdir}")
      val classpath = DevelopmentClasspath.classpathString(devdir)
      CoreLauncherDevInvoker.invokeJavaMain(
        productname = "cozy",
        devdir = devdir,
        classpath = classpath,
        mainclass = "cozy.launcher.CozyLauncherMain",
        args = args,
        cwd = Path.of(sys.props("user.dir")).toAbsolutePath.normalize,
        environment = Map("COZY_LAUNCHER_DEV_DELEGATED" -> "1"),
        argsFileEnvironmentKey = "COZY_LAUNCHER_ARGS_FILE"
      )
    }
  }
}

trait CozyRuntimeDevInvoker {
  def invoke(devdir: Path, args: Vector[String]): Int
}

object CozyRuntimeDevInvoker {
  object System extends CozyRuntimeDevInvoker {
    private val _invoker = CozyInvoker()

    def invoke(devdir: Path, args: Vector[String]): Int = {
      if (!Files.isDirectory(devdir) || !Files.isRegularFile(devdir.resolve("build.sbt")))
        throw CozyException(s"cozy runtime development directory not found: ${devdir}")
      _invoker.invoke(DevelopmentClasspath.classpath(devdir), args)
    }
  }
}
