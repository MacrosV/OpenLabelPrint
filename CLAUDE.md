# CLAUDE.md — OpenLabelPrint

## The gate

```
cd /media/shared/OpenLabelPrint && JAVA_HOME=/usr/lib/jvm/temurin-21-jdk ./gradlew test assembleDebug
```

Add `--offline` to prove nothing is downloaded. The build must work from the
machine's existing Gradle cache: AGP 8.11.1, Kotlin 2.2.20, Gradle 8.14, the
same as Lotkeeper's Android build. If Gradle wants to download something,
stop and ask rather than change a version. That is why:

- `settings.gradle.kts` maps plugin ids straight to their implementation
  artifacts (the plugin markers are not cached);
- tests use JUnit 4.13.2 and Hamcrest 1.3 from the Gradle distribution,
  through `project.extra["junit4"]` set in the root `build.gradle.kts`;
- the placeholder app uses the platform `Activity`, not AndroidX.

## protocol/ stands alone

`protocol/` is Apache-2.0 so that any app can copy it. It must never depend
on, or name, anything from another module of this repository, and nothing
GPL may be copied into it. This must print nothing:

```
grep -rn "import" protocol/src | grep -v "android\.\|java\.\|kotlin\."
```

So protocol tests write JUnit names out in full (`@org.junit.Test`), and the
AIDL spells out `io.github.macrosv.openlabelprint.protocol.IPrintCallback`.

The protocol only grows: new keys, new statuses, AIDL methods appended at the
end. Nothing changes meaning. Update `protocol/PROTOCOL.md` with any change,
and copy changes to Lotkeeper's copy of the AIDL.

## Licences

`protocol/` is Apache-2.0. Everything else is GPL-2.0-or-later. Code adapted
from DYMO's `LabelWriterDriver.cpp` keeps the Sanford L.P. copyright notice,
and `NOTICE` names it. Start each source file with its SPDX line.

## Comments say why

A doc comment explains the reason, not the mechanics. When the reason is a
decision somebody made, cite the person and the date, e.g. "the user
(2026-10-14) wants drivers as modules in one repo".
