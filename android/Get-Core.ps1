$ErrorActionPreference='Stop'
$archive=Join-Path $PSScriptRoot 'app/libs/hiddify-lib-android.tar.gz'
$target=Join-Path $PSScriptRoot 'app/libs'
New-Item -Force -ItemType Directory -Path $target | Out-Null
Invoke-WebRequest -Uri 'https://github.com/hiddify/hiddify-core/releases/download/v5.9.15/hiddify-lib-android.tar.gz' -OutFile $archive
if((Get-FileHash $archive).Hash -ne 'F63B14E4EF2B88BDF893F25C42169C09074E38DB03A8F26B64961406A8D22D5D'){throw 'Unexpected upstream archive'}
tar -xf $archive -C $target ./hiddify-core.aar
if((Get-FileHash "$target/hiddify-core.aar").Hash -ne 'EB965894552631C3C4102EE5A732B61F7FE8EE19F511BD682AB09F063EE75460'){throw 'Unexpected AAR'}
