find | grep -v xtract.sh | grep -v .zip | grep -v .git | xargs rm -rf
bsdtar -xf *.zip --strip-components=1 && rm *.zip