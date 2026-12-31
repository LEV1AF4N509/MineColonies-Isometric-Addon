# Building Colony Plan 0.8.0

Use JDK 21 and PowerShell 7. The script expects a local NeoForge 21.1.268 installation with the mapped Minecraft client, libraries and the mod versions listed in the README. Rival Colonies 0.9.0 is a compile-time dependency for the optional integration. Supply your own game and mod files.

```powershell
./build.ps1 -Libraries 'D:\Minecraft\libraries' -Mods 'D:\Minecraft\instance\mods' -Jdk 'D:\Java\jdk-21'
```

The script compiles into a fresh temporary directory, runs the camera projection checks and creates `colonyplan-0.8.0.jar` in the project root. Only the addon classes and resources are packaged. It does not install or launch the game.

Tested in single-player with MineColonies 1.1.1420 and Structurize 1.0.840. The addon uses version-specific APIs. If reporting a problem, include mod versions, the building style, reproduction steps and a screenshot. Remove personal data from logs before sharing.
