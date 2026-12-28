# Notas Úteis

App Android de notas pessoais com a paleta gamer roxa e azul do Agenda Gamer.

## Recursos

- Notas com título, descrição, categoria e marcação de favoritas.
- Busca em títulos, descrições e categorias; filtro por categoria e favoritas.
- Categorias editáveis, com cor própria.
- Tema neon, oceano, matrix, rosa ou fogo.
- PIN numérico de 4 a 8 dígitos, com atraso progressivo após tentativas incorretas.
- Desbloqueio biométrico opcional, quando disponível no aparelho.
- Cofre local criptografado com AES-GCM e chave protegida pelo Android Keystore.
- Backup e restauração em arquivo criptografado, protegido por senha separada.
- Bloqueio automático quando o app vai para segundo plano.

Os dados não são enviados a um servidor. O PIN protege o acesso ao app; não há recuperação de PIN. A senha de backup também não é salva: guarde-a separadamente, pois sem ela não será possível restaurar um arquivo.

## Gerar o APK

Abra esta pasta no Android Studio com Android SDK 34 e JDK 17, ou use Gradle 8.7:

```powershell
gradle assembleDebug
```

O APK de depuração será gerado em `app/build/outputs/apk/debug/app-debug.apk`. O workflow em `.github/workflows/build-apk.yml` também gera um APK de depuração a cada push.
