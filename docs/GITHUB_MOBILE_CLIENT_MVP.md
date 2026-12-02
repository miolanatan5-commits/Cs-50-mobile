# Cliente GitHub acessível para Android — plano de MVP

## Visão

Evoluir o CS50 Mobile para um cliente Android acessível por leitor de tela que permita a qualquer pessoa administrar repositórios GitHub pelo celular. O CS50 é o primeiro caso de uso, não o limite do produto.

## Primeira versão (MVP)

1. Autorizar uma conta GitHub pelo Device Flow: o app solicita um código, apresenta o código e o endereço oficial do GitHub com instruções faladas, e aguarda a autorização.
2. Depois do consentimento, mostrar a identidade autenticada e uma lista paginada dos repositórios que a pessoa pode acessar.
3. Abrir um repositório, navegar pelos arquivos e fazer upload de arquivos pequenos com confirmação explícita antes de gravar.
4. Criar um repositório com nome, descrição e visibilidade escolhidos pela pessoa, confirmando antes da criação.
5. Criar uma release e anexar APKs, mostrando nome, tamanho, tag e resumo antes de publicar.
6. Oferecer desconexão e revogação local da credencial facilmente, além de tratar expiração e autorização revogada.

O upload de APK deve usar o fluxo de assets de Releases, não commitar binários grandes na árvore Git.

## Autenticação e segurança

- Preferir um **GitHub App** ao OAuth App para usar permissões finas por tipo e acesso explícito aos repositórios. A documentação oficial descreve Device Flow para GitHub Apps e tokens de usuário com permissões limitadas pelo que tanto a pessoa quanto o app podem acessar.
- Registrar o app no GitHub com Device Flow habilitado. O `client_id` do app é identificador público; nenhum `client_secret`, token de usuário ou refresh token deve ser incluído no repositório ou em recursos públicos do APK.
- Guardar os tokens localmente usando criptografia apoiada pelo Android Keystore. Nunca escrever tokens em logs, clipboard, analytics, arquivos ou mensagens de erro.
- Usar tokens expirantes e renovação quando disponíveis; tratar respostas 401/403 e oferecer nova autorização sem apagar conteúdo do usuário.
- Solicitar apenas permissões necessárias. Para navegação: metadados/leitura; para alteração de arquivos e releases: permissão de conteúdo de repositório apropriada; para criação de repositórios, configurar e testar a permissão de usuário correspondente separadamente.
- Antes de ações destrutivas ou públicas (criar repo público, substituir arquivos, publicar release), apresentar resumo acessível e botão de confirmação.
- O app será um cliente de GitHub. O usuário escolhe repositórios disponíveis segundo seus próprios direitos; o app não deve contornar políticas de organizações, SSO ou permissões do GitHub.

## Acessibilidade desde o primeiro fluxo

- Tudo operável sem visão, sem gesto de arrastar e sem alvo apenas visual.
- TalkBack anuncia títulos, labels completos, estados, erros e progresso por live region; foco segue uma ordem previsível.
- Código de dispositivo deve ser apresentado como texto selecionável/copiável, com botão de copiar rotulado e confirmação falada; instruções devem anunciar a URL oficial como link.
- Polling mostra estado e tempo sem anúncios repetitivos; erros oferecem ação clara para tentar de novo.
- Navegação por listas e caminhos com nomes claros; estado vazio, carregando e falhas descritos em texto.
- Testar cada fluxo com TalkBack e controles externos/teclado, além de testes automatizados de semântica Compose.

## Estrutura técnica proposta

- `core/github/auth`: cliente HTTP do Device Flow, estados de polling e renovação/revogação.
- `core/github/security`: armazenamento de token cifrado com Android Keystore.
- `core/github/api`: chamadas GitHub REST com paginação, tratamento de rate limits e erros legíveis.
- `core/github/models`: conta, repositório, arquivo, release e asset.
- `ui/github`: telas de conexão, repositórios, detalhes, navegação de arquivos, upload e release.
- Reutilizar Compose/Kotlin e o padrão de ViewModel/StateFlow já existente. Separar operações GitHub da funcionalidade atual de SSH/check50/submit50.

## Etapas de implementação

- **Etapa 0 — Registro e configuração:** decidir nome final do produto, criar o GitHub App pertencente ao mantenedor, habilitar Device Flow, definir URL de privacidade/suporte e permissões iniciais; adicionar somente o `client_id` público à configuração de build.
- **Etapa 1 — Login:** Device Flow completo, status acessível, perfil autenticado, persistência segura e desconectar.
- **Etapa 2 — Leitura:** lista paginada de repositórios, busca, detalhes e árvore de arquivos.
- **Etapa 3 — Escrita:** criar repositório e enviar/atualizar arquivos pequenos, com prévia e confirmação.
- **Etapa 4 — Releases:** criar release e fazer upload de assets binários com progresso, cancelamento e verificação final.
- **Etapa 5 — Qualidade:** testes de TalkBack, testes de segurança e documentação de permissões/limites antes de distribuir publicamente.

## Bloqueio atual

A implementação do login pode começar com um `client_id` de desenvolvimento, mas precisa do registro de um GitHub App com Device Flow habilitado. A publicação para qualquer pessoa depende de testar a configuração real de permissões e o consentimento do GitHub. Até lá, não embutir token pessoal nem usar o token de manutenção do repositório dentro do app.

## Referências oficiais

- [GitHub OAuth Apps: autorização e Device Flow](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps)
- [GitHub Apps: gerar token de usuário](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app)
- [Permissões para GitHub Apps](https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/choosing-permissions-for-a-github-app)
- [GitHub REST API: Releases](https://docs.github.com/en/rest/releases/releases)
