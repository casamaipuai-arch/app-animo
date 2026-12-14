# Ánimo

App Android personal para seguir el estado de ánimo con datos medidos (no con la percepción del momento). Todo queda cifrado en el teléfono y la app no tiene permiso de internet.

## Fase 1 (esta versión)

| Señal | Cómo se mide |
| --- | --- |
| Sueño, hora de dormir y de levantarse | Tramo más largo con la pantalla apagada entre las 18 y las 14 |
| Pasos y quietud de día | Contador de pasos de hardware |
| Desbloqueos, pantalla, pantalla de noche | Estadísticas de uso de Android |
| Consumo pasivo, WhatsApp, apuestas | Tiempo por app, clasificado por paquete y categoría |
| Distancia, radio, horas fuera de casa, salidas nocturnas | Ubicación cada ~10 min (precisión balanceada) |
| Mensajes recibidos y personas que escribieron | Notificaciones de WhatsApp (solo conteos y hashes) |
| Compras y monto | Notificaciones de MercadoPago |
| Diarias y suplementos | Dos notificaciones fijas con un botón por ítem: cada toque suma 1 y al pasar del máximo vuelve a 0 |
| Sustancias | Notificación con días sin cada una y botón "Hoy nada" |

La pantalla "Señales" compara ayer contra la mediana de tus 28 días anteriores con un z robusto: (x − mediana) / (1,4826 · MAD). Las alertas y el puntaje por estado llegan en la fase 2, cuando haya base.

## Instalar

1. En el teléfono, abrí la última versión en *Releases* de este repo y bajá el `.apk`.
2. Abrilo y permití "instalar apps desconocidas" para el navegador o el gestor de archivos.
3. Abrí Ánimo → **Ajustes** y activá cada permiso de la lista.
4. Para el acceso a notificaciones, Android 15 puede decir "ajuste restringido". Andá a Ajustes del teléfono → Apps → Ánimo → menú ⋮ → **Permitir ajustes restringidos**, y volvé a intentar.
5. Activá "Batería sin restricciones" para que Android no corte el registro.
6. Cargá tu medicación y sustancias en Ajustes, y marcá tu casa estando en casa.

Las versiones nuevas se instalan encima de la anterior sin perder datos.

## Compilar

GitHub Actions compila en cada push a `main` y publica el APK como *Release*. Localmente: `./gradlew assembleDebug` con el SDK de Android instalado.

`app/debug.keystore` es una clave de debug estándar (contraseña `android`), incluida a propósito para que todos los APK tengan la misma firma.
