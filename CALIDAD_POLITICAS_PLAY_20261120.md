# Gamebooster — calidad y revisión de políticas Google Play
Fecha de inspección: 20-11-2026. Esta auditoría técnica **no equivale a aprobación de Google Play**.

## Correcciones técnicas
- Detekt detectó inicialmente 885 incidencias ponderadas. Se corrigieron puntos concretos: variable de bucle sin uso en `ConnectionOwnerResolver`, separación de denegación de seguridad vs fallo de transporte en `AdbShellConnectionUseCase` y errores previamente silenciados en `VipViewModel` y `AdbPairingNotificationService`.
- Se generó `app/detekt-baseline.xml` (760 entradas de problemas conocidos). `app/build.gradle.kts` usa esta baseline para que la tarea `:app:detekt` **rechace incidencias nuevas** sin desactivar reglas ni activar `ignoreFailures`. La deuda existente sigue presente y debe retirarse gradualmente: nunca regenerar la baseline por rutina.
- R8: `./gradlew :app:assembleDebug -PVERIFY_DEBUG_R8=true` ejecuta el shrinker de verdad con las mismas reglas scoped de producción y los IDs AdMob oficiales de prueba. Resultado inicial: BUILD SUCCESSFUL; `app/build/outputs/mapping/debug/seeds.txt` demuestra conservación de entradas ADB shell, root Binder, Room y ContentProvider. **No es una compilación release minificada** y no valida un teléfono.
- `./gradlew :app:validateReleaseBoundaries` pasó; las reglas scoped siguen habilitadas. `validatePlayPolicyContracts` añade una comprobación local del contrato de servicios VPN/accesibilidad, descripciones especiales FGS, permisos de alto riesgo inesperados y exclusión de materiales de confianza de la copia de seguridad.
- CI: `.github/workflows/android-quality.yml` incluye Detekt, Lint y validaciones de frontera/políticas sin credenciales de producción.

## Revisión de manifiesto y superficie de permisos
| Superficie | Estado leído | Exigencia pendiente fuera del código |
| --- | --- | --- |
| Target SDK | `targetSdk = 37` supera el mínimo Google Play de API 36 para nuevas apps/actualizaciones ordinarias desde agosto de 2026 | Validar APIs 37 en dispositivo real y restricciones OEM |
| VPN local | `LoopbackVpnFirewallService`, `BIND_VPN_SERVICE`, permiso del usuario y FGS `specialUse` | Declarar uso de VPN en ficha, explicar filtro local y tráfico/no recolección, grabar prueba, demostrar que NO hay desvío de anuncios ni monetización de tráfico |
| VPN híbrida | Experimental debug; indicadores de certificación de producción deben seguir desactivados | Protocolos, cifrado hasta endpoint aplicable y consentimiento reales, continuidad de red, pruebas de bloqueo/desbloqueo |
| AccessibilityService | Permiso BIND_ACCESSIBILITY_SERVICE, `canRetrieveWindowContent=false`, `canPerformGestures=false`; avisos/consentimiento en `gamebooster_v2.xml`; no declara `isAccessibilityTool=true` | Declaración de Accesibilidad en Play Console, revisión de aviso destacado separado y video de consentimiento y negativa |
| Foreground Service | Cuatro servicios `specialUse` con subtipos declarados: overlay, sesión, VPN, emparejamiento ADB | Formularios y video(s) por caso; Google Play decide si specialUse corresponde. El usuario debe poder detener cada servicio |
| Red local | `ACCESS_LOCAL_NETWORK` para ADB TLS/mDNS, SDK objetivo 37 | Preparar justificación de función esencial y por qué el selector de dispositivo es insuficiente. Política anunciada de aplicación futura 25-08-2027; seguir fecha vigente |
| Superposición y ajustes especiales | `SYSTEM_ALERT_WINDOW`, `WRITE_SETTINGS`, `PACKAGE_USAGE_STATS`, `ACCESS_NOTIFICATION_POLICY` | Solicitar únicamente cuando corresponda, respetar rechazo y contar con explicación/funcionalidad sin permiso |
| Notificaciones y reinicio | `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED` | Revisar puesta en marcha explícita tras reinicio y que no se inicien servicios especiales sin consentimiento |
| Ads/privacy | ID oficial de prueba AdMob debug; manifiesto fusionado incorpora AD_ID, ACCESS_ADSERVICES_AD_ID / ATTRIBUTION / TOPICS | Declaración de datos/identificadores y publicidad, UMP, Política de privacidad, datos recogidos por SDK, ID producción real antes de publicación |
| IPC/daemon | `AdbShellHandoffProvider` exportado, interfaz call protegida en código por UID shell 2000, token y generación; daemon empaquetado en APK | Prueba en hardware, revisar exportación y permisos en manifiesto release fusionado; impedir descarga de ejecutables externos |

La copia de seguridad actual permite `game_profiles.v1` y `gb_manual_hidden_games.xml`, no el registro de eventos VIP ni las llaves ADB.
La configuración de publicación sigue intencionalmente bloqueada por `REWARDS_API_BASE_URL` y demás valores reales de producción; no completar con datos inventados.

## Pruebas de cierre y límites
- Ejecutar `:app:validatePlayPolicyContracts :app:validateReleaseBoundaries :app:detekt :app:lintDebug :app:testDebugUnitTest :core:test :privileged:testDebugUnitTest :app:assembleDebug`.
- `:app:assembleAndroidTest` compila el APK instrumentado, pero no equivale a ejecutar sus casos sin dispositivos.
- No se realizaron acciones Play Console, envíos a Play ni afirmación de aprobación automática de permisos.
- R8 opt-in no debe ser el APK debug de entrega: tras probar minificación, recompilar sin `VERIFY_DEBUG_R8` y comparar hash/archivos.

## Fuentes oficiales revisadas (20-11-2026)
- Nivel de API Google Play: https://developer.android.com/google/play/requirements/target-sdk
- Permisos sensibles y VPN: https://support.google.com/googleplay/android-developer/answer/16558241
- Uso de AccessibilityService: https://support.google.com/googleplay/android-developer/answer/10964491
- Foreground Services: https://support.google.com/googleplay/android-developer/answer/13392821
- Abuso de dispositivos/red y prohibiciones de anuncios: https://support.google.com/googleplay/android-developer/answer/16559646
- Anuncio de octubre 2026 y futura política de red local: https://support.google.com/googleplay/android-developer/answer/18100766
- Vista previa de políticas 2027: https://support.google.com/googleplay/android-developer/answer/16909972

## Resultado final confirmado
- `:app:validatePlayPolicyContracts`, `:app:validateReleaseBoundaries`, `:app:detekt`, `:core:test`, `:privileged:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:assembleAndroidTest`, `:vpnprobe:assembleDebug`, `:app:assembleDebug`, `:app:lintDebug`: BUILD SUCCESSFUL, código 0.
- Pruebas JVM: **555, 0 fallos, 0 errores**. AndroidTest: APK compilado, NO ejecutado sin dispositivo.
- R8 debug opcional con `VERIFY_DEBUG_R8=true`: BUILD SUCCESSFUL, entradas críticas conservadas en `seeds.txt`. Después se recompiló el debug normal sin minificar.
- Detekt: tarea exitosa con baseline de 760 identificadores preexistentes. Antes del baseline la comprobación señalaba 884 incidencias ponderadas tras correcciones (frente a 885 al iniciar). El éxito de Detekt no significa deuda cero.
- Lint debug: 0 errores y 8 advertencias. El árbol mantiene deprecaciones Gradle/AGP por abordar en una migración separada.
- `tools/verify_native_16kb.py` sobre el APK final: **16 JNI + 2 ELF ARM**, todos correctamente alineados; 0 errores. `git diff --check`: 0.
- APK normal definitivo: `C:\Users\carsh\AndroidStudioProjects\Gamebooster\app\build\outputs\apk\debug\app-debug.apk` (51,862,730 bytes). SHA-256 **A1DB35A9820672AB4A87AAE337AE26CEA8C8D58DE38A43A6B55BB5DEEAB924CB**.
- Todos los cambios locales anteriores siguen intactos; no se modificaron valores de producción ni se publicó en Google Play.
