# Native installers for provconvert

`provconvert.install4j` is an [install4j](https://www.ej-technologies.com/install4j) 13.2 project.
It bundles Java 21, so users do not need Java. Only the Windows installer is defined so far.
It installs for the current user, without admin rights, and adds `provconvert` to their PATH.
Graphviz (`dot`) is not included: it is needed for graphical output such as SVG and PDF.

## Build

    mvn package -Pinstall4j

The installer is written to `target/media`. The build needs an install4j licence key: enter it once
in the install4j application, or set the environment variable `INSTALL4J_LICENSE_KEY`.
Never commit the key. Maven downloads install4j itself, unless `-Dinstall4j.home=...` gives its location.

Installers built with an evaluation key are for evaluating install4j only: do not release them.

## Test on Windows

`test-windows.ps1` installs, runs and uninstalls provconvert. The GitHub Actions workflow
`windows-installer.yml` runs it on an installer uploaded to a draft release.
