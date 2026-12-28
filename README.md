# Notas Úteis

Bloco de notas gamer para Android e Windows, com a paleta roxa e azul do Agenda Gamer.

## Recursos

- Notas com título, descrição, categoria e favoritas.
- Busca, temas, categorias personalizadas, PIN e backups criptografados.
- No Android, o cofre local usa AES-GCM e uma chave protegida pelo Android Keystore; biometria é opcional.
- No Windows, o PIN e o cofre ficam protegidos pela criptografia do usuário do Windows (DPAPI). Biometria não está disponível nesta versão.
- Sincronização opcional entre Android e Windows por um Gist secreto do GitHub. Notas, categorias e exclusões são criptografadas no aparelho antes do envio e mescladas por data de alteração.

## Sincronização entre aparelhos

1. Em **Configurações → Sincronização na nuvem**, crie um token pessoal do GitHub com a permissão `gist`.
2. Crie uma senha de criptografia com pelo menos 10 caracteres. Use exatamente a mesma senha em cada aparelho e guarde-a em local seguro.
3. Cole o token e a senha no Notas Úteis e toque em **Conectar e sincronizar**. O app guarda essas credenciais criptografadas no dispositivo.
4. Repita a conexão no outro aparelho usando a mesma conta GitHub e senha de criptografia.

O Gist é do tipo “secret” (não listado), não privado: alguém com o link do Gist pode baixar o arquivo. O arquivo contém apenas dados criptografados; a senha não é enviada ao GitHub e não pode ser recuperada. Revogue o token em GitHub → Settings → Developer settings → Personal access tokens se ele for perdido ou exposto. Desconectar um aparelho não apaga o Gist nem os dados locais.

## Windows

As versões publicadas incluem instalador e executável portátil. O instalador permite escolher a pasta e cria atalhos. Na primeira abertura, crie o PIN local de quatro dígitos. Como os executáveis não são assinados por um certificado comercial, o Windows pode mostrar o aviso do SmartScreen. Para compilar localmente, use Node.js 22:

```powershell
cd desktop
npm ci
npm run dist
```

O workflow gera `NotasUteis-Setup.exe` e `NotasUteis-portatil.exe`. Os builds automáticos ficam em [Releases do repositório](https://github.com/Jeffin-PVP/Notas-Uteis/releases).

## Android

Abra o projeto no Android Studio com Android SDK 34 e JDK 17, ou use Gradle 8.7:

```powershell
gradle assembleDebug
```

O APK de depuração fica em `app/build/outputs/apk/debug/app-debug.apk`.

### Assinatura dos builds Android no GitHub Actions

O workflow usa estes repository secrets:

| Secret | Valor |
|---|---|
| `KEYSTORE_BASE64` | Conteúdo Base64 do arquivo JKS de assinatura |
| `KEYSTORE_PASSWORD` | Senha escolhida para o keystore |
| `KEY_ALIAS` | Alias da chave de assinatura |

O keystore deve ser criado uma única vez e guardado em local seguro. Não o envie ao repositório. Builds Android assinados com uma chave diferente não atualizam a instalação existente.

## GitHub Releases

Cada push na branch `main` (ou execução manual do workflow) compila o APK assinado e os dois aplicativos Windows. Quando todos os builds passam, o workflow publica os arquivos em uma **pre-release** do repositório, com uma tag `build-*`. Isso mantém builds automáticos separados das versões estáveis.
