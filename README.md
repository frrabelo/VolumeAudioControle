# Anjo do Volume (Android / Kotlin)

Aplicativo Android nativo em Kotlin projetado para rodar em segundo plano como um "anjo da guarda" do controle de volume, impedindo que o áudio caia para `0%` (inclusive ao conectar fones P2, USB-C ou Bluetooth) e restaurando automaticamente o nível fixado pelo usuário.

Compilado 100% na nuvem via **GitHub Actions** — não precisa instalar Android Studio nem Android SDK no computador.

---

## Funcionalidades implementadas

- **Compatibilidade ampla:** Android 8.0 (`minSdk 26`) até Android 15+ (`targetSdk 35`).
- **Monitoramento híbrido sem loop destrutivo:**
  - **Eventos instantâneos:** observa mudanças no sistema (`ContentObserver`), broadcast `VOLUME_CHANGED_ACTION` e trocas de dispositivo de áudio (`AudioDeviceCallback` + eventos de fone P2 / USB-C / Bluetooth), com re-checagem escalonada (`0ms`, `150ms`, `450ms`, `1000ms`) após conectar/desconectar fones.
  - **Ciclo randômico de segurança (opcional):** verificação leve em intervalos aleatórios entre **2,5s e 5,5s** (dormindo entre ciclos, sem gastar CPU).
  - **Proteção contra Volume Seguro:** se o Android bloquear o volume acima de ~70–80% no fone P2, o app respeita temporariamente o teto máximo permitido sem entrar em loop infinito, mas continua impedindo qualquer queda para `0%`.
- **Início automático no boot:** `BootReceiver` reinicia o serviço ao ligar o aparelho (quando a proteção estiver ativada).
- **Pausa rápida na notificação:** botão **Pausar / Retomar** direto na notificação silenciosa.
- **Checklist de permissões no app:** botões diretos para liberar **Notificações (Android 13+)**, **Bateria sem restrições**, **Acesso ao "Não Perturbe"** e atalho de configurações por fabricante.

---

## Como compilar o `.apk` no GitHub Actions (sem SDK no PC)

> **Importante:** O GitHub Actions só executa arquivos de `.github/workflows/` que estiverem na **raiz do repositório Git**. Por isso, inicialize o Git **dentro desta pasta `projeto`** (ou mova a pasta `.github` para a raiz caso suba a pasta pai).

1. Crie um repositório no GitHub (público ou privado).
2. No terminal, dentro de `C:\github_Projetos\VolumeAudioControle\projeto`, envie os arquivos:
   ```powershell
   cd C:\github_Projetos\VolumeAudioControle\projeto
   git init
   git branch -M main
   git add .
   git commit -m "Versão inicial do Anjo do Volume"
   git remote add origin https://github.com/SEU_USUARIO/SEU_REPOSITORIO.git
   git push -u origin main
   ```
3. Acesse seu repositório no GitHub -> aba **Actions** -> clique na execução **Build Android APK**.
4. Ao concluir (~2 a 4 minutos), role até **Artifacts** e baixe `AnjoDoVolume-debug-apk.zip`.
5. Extraia o `app-debug.apk`, envie para os celulares e instale (habilitando *"Instalar apps desconhecidos"*).

---

## Como configurar em cada celular após instalar

1. Abra o **Anjo do Volume** pelo menos uma vez (obrigatório para o Android liberar o início no boot).
2. Escolha o percentual desejado (ex.: `60%`).
3. No card **Permissões do Aparelho**, configure:
   - **Notificações (Android 13+):** Permitir.
   - **Bateria sem restrições:** Liberar (evita que o sistema encerre o app em segundo plano).
   - **Acesso ao Não Perturbe:** Permitir (necessário se quiser travar também Toque, além de Mídia).
   - **Xiaomi / Redmi / Poco / Realme / Oppo:** toque em *Abrir Configurações do App* e ative **Início automático (Autostart)**.
4. Ative a chave **Proteção Ativa**.

---

## (Opcional) Assinatura fixa para atualizações sem desinstalar

Sem uma chave fixa, cada build `debug` no GitHub Actions usa uma chave temporária diferente — então, ao lançar uma versão nova, será preciso desinstalar a antiga antes de instalar a nova.

Se quiser gerar **APK Release** com assinatura fixa (para instalar atualizações por cima), configure estes 4 segredos em **Settings > Secrets and variables > Actions** no GitHub:
- `KEYSTORE_BASE64`: arquivo `.jks` convertido em Base64
- `KEYSTORE_PASSWORD`: senha do keystore
- `KEY_ALIAS`: alias da chave
- `KEY_PASSWORD`: senha da chave
