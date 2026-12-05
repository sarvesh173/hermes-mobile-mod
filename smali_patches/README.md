Smali files the mod changes, relative to a fresh `apktool d --no-res` tree.
Regenerate `smali_out/` from the base APK, then `cp -a smali_patches/. smali_out/`.
These are the only smali files that reference `HermesBridge`.
