plugins {
    id("dev.kikugie.stonecutter")
    id("gg.meza.stonecraft")
    idea
}
stonecutter active "1.20.1-forge"

idea.module {
    excludeDirs.addAll(listOf(file("src/main/java"), file("tools/dlc-javafx-manager")))
}
