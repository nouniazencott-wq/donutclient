// Turns a project into the full set of files on disk: the model's sources and
// textures plus every build file. Build files are produced here, from a
// template that was verified to build, rather than written by the model.

import { textureToPng } from './png.js';
import { analyze } from './project.js';
import { JAVA_TARGET as TARGET } from './versions.js';
import { GRADLEW, GRADLEW_BAT, wrapperJarBytes } from './wrapper.js';

const json = (value) => JSON.stringify(value, null, 2) + '\n';

function buildGradle(project) {
  return `plugins {
    // Minecraft 26.x ships unobfuscated, so this is the non-remapping Loom plugin.
    id 'net.fabricmc.fabric-loom' version "\${loom_version}"
}

version = project.mod_version
group = project.maven_group

base {
    archivesName = project.archives_base_name
}

loom {
    // Client-only code lives in src/client so it can never load on a server.
    splitEnvironmentSourceSets()

    mods {
        "${project.id}" {
            sourceSet sourceSets.main
            sourceSet sourceSets.client
        }
    }
}

dependencies {
    minecraft "com.mojang:minecraft:\${project.minecraft_version}"
    implementation "net.fabricmc:fabric-loader:\${project.loader_version}"
    implementation "net.fabricmc.fabric-api:fabric-api:\${project.fabric_api_version}"
}

processResources {
    def version = project.version
    inputs.property "version", version

    filesMatching("fabric.mod.json") {
        expand "version": version
    }
}

tasks.withType(JavaCompile).configureEach {
    it.options.release = ${TARGET.java}
    it.options.encoding = "UTF-8"
}

java {
    sourceCompatibility = JavaVersion.VERSION_${TARGET.java}
    targetCompatibility = JavaVersion.VERSION_${TARGET.java}
}
`;
}

function gradleProperties(project) {
  return `org.gradle.jvmargs=-Xmx2G
org.gradle.parallel=true

# Versions: https://fabricmc.net/develop
minecraft_version=${TARGET.minecraft}
loader_version=${TARGET.loader}
loom_version=${TARGET.loom}
fabric_api_version=${TARGET.fabricApi}

mod_version=1.0.0
maven_group=${analyze(project).basePackage ?? 'com.shard.' + project.id.replace(/_/g, '')}
archives_base_name=${project.id}
`;
}

const settingsGradle = (project) => `pluginManagement {
    repositories {
        maven {
            name = 'Fabric'
            url = 'https://maven.fabricmc.net/'
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = '${project.id}'
`;

const wrapperProperties = `distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\\://services.gradle.org/distributions/gradle-${TARGET.gradle}-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
`;

function fabricModJson(project) {
  const { entrypoints, mixins, icon } = analyze(project);
  const clientOnly = entrypoints.main.length === 0 && entrypoints.client.length > 0;
  const mod = {
    schemaVersion: 1,
    id: project.id,
    version: '${version}',
    name: project.name,
    description: project.description || `${project.name}, made with Shard AI.`,
    authors: ['Made with Shard AI'],
    license: 'MIT',
    ...(icon ? { icon } : {}),
    // Cheat mods load on game clients only (which includes single-player's
    // built-in server), so they can never be installed on a dedicated server.
    environment: clientOnly || project.cheats ? 'client' : '*',
    entrypoints: {
      ...(entrypoints.main.length ? { main: entrypoints.main } : {}),
      ...(entrypoints.client.length ? { client: entrypoints.client } : {}),
    },
    ...(mixins.package ? { mixins: [`${project.id}.mixins.json`] } : {}),
    depends: {
      fabricloader: `>=${TARGET.loader}`,
      minecraft: `~${TARGET.minecraft}`,
      java: `>=${TARGET.java}`,
      'fabric-api': '*',
    },
  };
  return json(mod);
}

function mixinsJson(project) {
  const { mixins } = analyze(project);
  return json({
    required: true,
    package: mixins.package,
    compatibilityLevel: `JAVA_${TARGET.java}`,
    mixins: mixins.common,
    client: mixins.client,
    injectors: { defaultRequire: 1 },
  });
}

const workflow = `# Builds the mod on GitHub so you do not need Java on your own computer.
# After a push: open the Actions tab, pick the latest run, download "mod-jar".
name: Build mod

on:
  push:
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '${TARGET.java}'
      - name: Build
        run: |
          chmod +x ./gradlew
          ./gradlew build
      - uses: actions/upload-artifact@v4
        with:
          name: mod-jar
          path: |
            build/libs/*.jar
            !build/libs/*-sources.jar
`;

function readme(project) {
  const notes = project.notes ? `\n## What it does\n\n${project.notes}\n` : '';
  const lock = project.cheats
    ? '\n> **Single-player only.** This is a cheat mod. Its features switch themselves off on multiplayer servers and when a world is opened to LAN.\n'
    : '';
  return `# ${project.name}

${project.description || 'A Minecraft mod made with Shard AI.'}

Fabric mod for Minecraft **${TARGET.minecraft}**.
${lock}${notes}
## Get the .jar

**On your computer** (needs [JDK ${TARGET.java}](https://adoptium.net)):

\`\`\`bash
./gradlew build
\`\`\`

On Windows use \`gradlew.bat build\`. The mod is then at \`build/libs/${project.id}-1.0.0.jar\`.
The first build downloads Minecraft and takes a few minutes.

**Or let GitHub build it:** upload this folder to a GitHub repository, open the
**Actions** tab, wait for "Build mod" to finish and download \`mod-jar\`.

## Play

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for Minecraft ${TARGET.minecraft}.
2. Put \`${project.id}-1.0.0.jar\` and [Fabric API](https://modrinth.com/mod/fabric-api) in your \`.minecraft/mods\` folder.
3. Start the game with the Fabric profile.

To try it without installing anything: \`./gradlew runClient\`.
`;
}

// The lock every single-player cheat mod is built around. Generated here, not
// written by the model, and verified against Minecraft ${TARGET.minecraft}.
const guardMain = (pkg) => `package ${pkg};

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * Single-player lock (generated by Shard AI).
 *
 * The cheats in this mod only run inside your own single-player world. They
 * switch off on dedicated servers, on servers you join, and as soon as a
 * single-player world is opened to LAN.
 */
public final class SinglePlayerOnly {
    public static boolean allowed(MinecraftServer server) {
        return server != null && !server.isDedicatedServer() && server.isSingleplayer() && !server.isPublished();
    }

    /** False on the client side of a world: server-side cheat logic only. */
    public static boolean allowed(Level level) {
        return level instanceof ServerLevel serverLevel && allowed(serverLevel.getServer());
    }

    public static boolean allowed(Entity entity) {
        return entity != null && allowed(entity.level());
    }

    private SinglePlayerOnly() {}
}
`;

const guardClient = (pkg) => `package ${pkg};

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

/** Single-player lock for client-side code (generated by Shard AI). */
public final class SinglePlayerOnlyClient {
    public static boolean allowed() {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        return mc.hasSingleplayerServer() && server != null && !server.isPublished();
    }

    private SinglePlayerOnlyClient() {}
}
`;

const gitignore = `.gradle/
build/
run/
out/
.idea/
*.iml
.vscode/
`;

/**
 * Every file of the finished project.
 * @returns {{path: string, data: string|Uint8Array, executable?: boolean}[]}
 */
export function buildFiles(project) {
  const { mixins, basePackage } = analyze(project);
  const files = [
    { path: 'build.gradle', data: buildGradle(project) },
    { path: 'settings.gradle', data: settingsGradle(project) },
    { path: 'gradle.properties', data: gradleProperties(project) },
    { path: 'gradlew', data: GRADLEW, executable: true },
    { path: 'gradlew.bat', data: GRADLEW_BAT },
    { path: 'gradle/wrapper/gradle-wrapper.jar', data: wrapperJarBytes() },
    { path: 'gradle/wrapper/gradle-wrapper.properties', data: wrapperProperties },
    { path: '.gitignore', data: gitignore },
    { path: '.github/workflows/build.yml', data: workflow },
    { path: 'README.md', data: readme(project) },
    { path: 'src/main/resources/fabric.mod.json', data: fabricModJson(project) },
  ];
  if (mixins.package) {
    files.push({ path: `src/main/resources/${project.id}.mixins.json`, data: mixinsJson(project) });
  }
  if (project.cheats && basePackage) {
    const folder = basePackage.replace(/\./g, '/');
    files.push({ path: `src/main/java/${folder}/SinglePlayerOnly.java`, data: guardMain(basePackage) });
    files.push({ path: `src/client/java/${folder}/SinglePlayerOnlyClient.java`, data: guardClient(basePackage) });
  }
  // Lets Shard AI reopen this exact mod later (My mods > Open a saved mod).
  files.push({ path: 'shard-project.json', data: JSON.stringify(project, null, 2) + '\n' });
  for (const file of project.files) {
    if (file.kind === 'texture') {
      const texture = textureToPng(file.content);
      if (texture) files.push({ path: file.path, data: texture.png });
    } else {
      files.push({ path: file.path, data: file.content });
    }
  }
  return files;
}
