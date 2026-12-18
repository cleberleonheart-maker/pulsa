plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // F1/E8: gerador do Room. Declarado agora, so passa a gerar algo em E8.
    id("com.google.devtools.ksp")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// "Login com Google" — Web client ID (do Google Cloud Console).
// Configure em gradle.properties (googleWebClientId=...) ou na env GOOGLE_WEB_CLIENT_ID.
val googleWebClientId: String = (
    (project.findProperty("googleWebClientId") as String?)
        ?: System.getenv("GOOGLE_WEB_CLIENT_ID")
        ?: ""
)

android {
    namespace = "com.pulsa.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pulsa.player"
        minSdk = 23
        targetSdk = 34
        versionCode = 264
        versionName = "5.12.67"
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // A chave de **release** tem que vir do ambiente (secrets do CI ou keystore local).
    // O padrão antigo era a chave de debug do Android — `android`/`androiddebugkey` — e ela
    // estava commitada no repositório (`app/keystore/pulsa.keystore`). Essa chave é pública:
    // com ela, qualquer pessoa gera um APK com o mesmo `applicationId` e a mesma assinatura,
    // e o Android aceita como atualização do Pulsa — a própria checagem de assinatura do app
    // (`util/UpdateChecker`) passaria. Sem as variáveis, o arquivo apontado não existe e o
    // build do release falha: melhor não publicar do que publicar um APK falsificável.
    signingConfigs {
        create("pulsaRelease") {
            val env = System.getenv()
            storeFile = file(env["KEYSTORE_PATH"] ?: "keystore/pulsa.keystore")
            storePassword = env["KEYSTORE_PASSWORD"].orEmpty()
            keyAlias = env["KEY_ALIAS"].orEmpty()
            keyPassword = env["KEY_PASSWORD"].orEmpty()
        }

        create("pulsaDebug") {
            val env = System.getenv()
            storeFile = file(env["KEYSTORE_PATH"] ?: "keystore/pulsa.keystore")
            // Variável de ambiente vazia não pode virar senha: o fallback abaixo é o que
            // segura o build local sem credencial no ambiente.
            storePassword = env["KEYSTORE_PASSWORD"]?.takeIf { it.isNotBlank() } ?: "android"
            keyAlias = env["KEY_ALIAS"]?.takeIf { it.isNotBlank() } ?: "androiddebugkey"
            keyPassword = env["KEY_PASSWORD"]?.takeIf { it.isNotBlank() } ?: "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = if (file("keystore/pulsa.keystore").exists()) {
                signingConfigs.getByName("pulsaDebug")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("pulsaRelease")
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        baseline = file("lint-baseline.xml")
        htmlReport = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // O leitor de QR (zxing) usa APIs de java.* que não existem antes do Android 8; o
        // desugaring as reescreve para o minSdk 23 sem precisar subir o mínimo do app.
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-extractor:1.3.1")
    implementation("androidx.media3:media3-common:1.3.1")
    // F1: sessao/biblioteca de midia (E2/E6), HLS/DASH do radio e do video (E4/E5),
    // OkHttp como DataSource, Room para playlists/favoritas (E8) e WorkManager para o
    // trabalho de fundo (E9). Nada e usado ainda - E1 e so dependencia, comportamento zero.
    implementation("androidx.media3:media3-session:1.3.1")
    // Legendas (SRT/VTT/ASS) no video: traz o SubtitleView e os parsers de SRT/VTT que o
    // PlayerView usa. Sem isso o Media3 decodifica a legenda mas nao ha onde desenhar.
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.3.1")
    implementation("androidx.media3:media3-transformer:1.3.1")
    implementation("androidx.media3:media3-effect:1.3.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.android.gms:play-services-auth:20.7.0")
    // Google Cast
    implementation("com.google.android.gms:play-services-cast-framework:21.4.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation("androidx.media3:media3-cast:1.3.1")
    // Wear OS: Data Layer (mensagens do relógio para o `WearBridgeService`).
    implementation("com.google.android.gms:play-services-wearable:18.1.0")
    // Sessão "ouvir juntos": QR do código. O core gera a imagem no host; o embedded traz a
    // câmera/prévia pronta pro convidado escanear — tudo offline, sem Play Services.
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    // `org.json` do Android é stub nas unidades JVM ("not mocked"): qualquer `put` estoura.
    // A implementação real da referência é a mesma API, então dá para exercitar o backup e o
    // restore de verdade nos testes, em vez de ficar só no `kspDebugKotlin` passando.
    testImplementation("org.json:json:20240303")
    // Sobe o `:wear:assembleRelease` e embute o APK do relógio no APK do celular.
    // A versão/assinatura do módulo `:wear` é lida do mesmo build.gradle.kts (ver :wear).
    wearApp(project(":wear"))
}
