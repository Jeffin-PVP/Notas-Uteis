# Notas Úteis

App Android de notas pessoais com a paleta gamer roxa e azul do Agenda Gamer.

## Recursos

- Notas com título, descrição, categoria e marcação de favoritas.
- Busca em títulos, descrições e categorias; filtro por categoria e favoritas.
- Toque para visualizar uma nota; use o lápis para editá-la.
- Categorias editáveis, com cor própria.
- Tema neon, oceano, matrix, rosa ou fogo.
- Senha numérica de 4 dígitos, com confirmação, teclado e bloqueio de 30 segundos após cinco erros.
- Desbloqueio biométrico opcional, quando disponível no aparelho.
- Cofre local criptografado com AES-GCM e chave protegida pelo Android Keystore.
- Backup e restauração em arquivo criptografado, protegido por senha separada.
- Bloqueio automático quando o app vai para segundo plano.

Os dados não são enviados a um servidor. O PIN protege o acesso ao app; não há recuperação de PIN. A senha de backup também não é salva: guarde-a separadamente, pois sem ela não será possível restaurar um arquivo.

## Gerar um APK local de teste

Abra esta pasta no Android Studio com Android SDK 34 e JDK 17, ou use Gradle 8.7:

```powershell
gradle assembleDebug
```

O APK de depuração será gerado em `app/build/outputs/apk/debug/app-debug.apk`.

## Assinar builds do GitHub Actions

O workflow gera um APK `release` assinado. Crie **uma única vez** um keystore, localmente, com o JDK/Android Studio:

```powershell
keytool -genkeypair -v -storetype JKS -keystore notas-uteis-release.jks -alias notas-uteis-release -keyalg RSA -keysize 2048 -validity 10000
```

Defina uma senha para o keystore e, quando solicitado, pressione Enter para usar a mesma senha na chave. Não perca nem recrie esse arquivo: futuras instalações só atualizam o app se forem assinadas com a mesma chave.

Converta o arquivo para Base64 no PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\notas-uteis-release.jks))) | Set-Clipboard
```

No repositório GitHub, abra **Settings → Secrets and variables → Actions** e crie estes repository secrets:

| Secret | Valor |
|---|---|
| `KEYSTORE_BASE64` | Conteúdo Base64 copiado para a área de transferência |
| `KEYSTORE_PASSWORD` | Senha escolhida para o keystore |
| `KEY_ALIAS` | `notas-uteis-release` |

O workflow `.github/workflows/build-apk.yml` roda em cada push e também pode ser iniciado em **Actions → Build signed Android APK → Run workflow**. Baixe `NotasUteis-release-apk` nos artifacts da execução. Cada execução recebe um `versionCode` maior para permitir instalar as atualizações por cima.

Se já instalou uma versão de depuração, a primeira instalação assinada com esta nova chave exige desinstalar a versão de depuração uma vez. Depois disso, builds com o mesmo keystore atualizam o app sem desinstalação. O arquivo `.jks` está no `.gitignore`; nunca o envie ao repositório.
