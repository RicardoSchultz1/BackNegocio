# Endpoints da API

Base URL (local): `http://localhost:8081`

## Mudancas de regra de negocio (Jun/2026)

1. Soft delete de usuario
- `DELETE /usuarios/{id}` nao remove fisicamente: marca `ativo = false`.
- Efeito: usuario inativo nao autentica e nao aparece em listagens funcionais.

2. Login/JWT com filtro de usuario ativo
- Login usa busca por usuario ativo.
- Filtro JWT ignora usuario inexistente ou inativo ao montar contexto de seguranca.

3. Filtro de ativos em listagens de pessoas
- `GET /usuarios/all` retorna apenas usuarios ativos.
- `GET /equipes/{id}/funcionarios` retorna apenas usuarios ativos vinculados a equipe.

4. Mudanca de endpoints publicos
- Publicos: `POST /usuarios/login`, `POST /empresas/create`, `GET /equipes/access`, `PUT /arquivos/{id}/status`.
- Os demais endpoints exigem JWT no estado atual da API.

5. Regra temporaria na alteracao de status
- `PUT /arquivos/{id}/status` e publico.
- Regra atual de implementacao: a operacao e forçada para `arquivoId = 2` no controller.

6. Contrato de equipes acessiveis para selecao no front
- `GET /equipes/access` retorna somente `id`, `nome` e `caminho`.

7. Criacao e manutencao fisica de pastas por caminho de equipe
- `POST /folders/create` exige `caminhoEquipe`.
- O caminho enviado deve corresponder ao caminho configurado da equipe.
- Criacao, rename e move de pasta sincronizam filesystem dentro do caminho da equipe.

8. Consulta de arquivo por caminho
- `GET /arquivos/by-path?path=...` retorna os metadados do arquivo a partir do caminho completo.

## Autenticacao e autorizacao

- Publicos (sem token):
  - `POST /usuarios/login`
  - `POST /empresas/create`
  - `GET /equipes/access`
  - `PUT /arquivos/{id}/status`
- Protegidos (exigem JWT):
  - Todos os demais endpoints
- Restricao por role:
  - `POST /usuarios/create-new-worker` exige `ROLE_ADM` (`@PreAuthorize("hasRole('ADM')")`)
  - `POST /usuarios/add-to-equipe` exige `ROLE_ADM` (`@PreAuthorize("hasRole('ADM')")`)
  - [ADICIONADO] `POST /usuarios/sync-equipes` exige `ROLE_ADM` (`@PreAuthorize("hasRole('ADM')")`)

## Usuarios (`/usuarios`)

- `POST /usuarios/create`
  - Body: `UsuarioCreateDTO`
  - Observacao: aceita `idEquipe` (legado) e `idsEquipes` (novo)
  - Response: `201 Created` com `UsuarioResponseDTO`

- `POST /usuarios/login`
  - Body: `UsuarioLoginRequestDTO`
  - [MODIFICADO] Login permitido apenas para usuario ativo (`ativo = true`)
  - Response: `200 OK` com `UsuarioLoginResponseDTO` (token, `idEquipe` legado e `idsEquipes`)

- `GET /usuarios/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Response: `200 OK` com `UsuarioResponseDTO`

- `GET /usuarios/all`
  - [MODIFICADO] Retorna somente usuarios ativos
  - Response: `200 OK` com `List<UsuarioResponseDTO>`

- [ADICIONADO] `PUT /usuarios/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Body: `UsuarioUpdateDTO`
  - Campos atualizaveis: `nome`, `email`, `senha`, `admSistema`, `idEquipe` e `idsEquipes`
  - Regra: `idEquipe`/`idsEquipes` sao opcionais, e quando enviados substituem o vinculo de equipes
  - Response: `200 OK` com `UsuarioResponseDTO`

- `DELETE /usuarios/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - [MODIFICADO] Soft delete: atualiza `ativo = false` (nao remove registro fisicamente)
  - Response: `204 No Content`

- `POST /usuarios/create-new-worker`
  - Body: `UsuarioCreateDTO`
  - Requer usuario autenticado com role `ADM`
  - Response: `201 Created` com `UsuarioResponseDTO`

- `POST /usuarios/add-to-equipe`
  - Body: `UsuarioEquipeAssignDTO`
  - Requer usuario autenticado com role `ADM`
  - Regra: equipe de destino deve pertencer a empresa do ADM
  - Response: `200 OK` com `UsuarioResponseDTO`

- [ADICIONADO] `POST /usuarios/sync-equipes`
  - Body: `UsuarioEquipesSyncDTO`
  - Requer usuario autenticado com role `ADM`
  - Regra: o front envia a lista final completa de equipes do usuario e o backend aplica adicoes/remocoes necessarias
  - Regra: todas as equipes devem pertencer a empresa do ADM autenticado
  - Response: `200 OK` com `UsuarioResponseDTO`

## Empresas (`/empresas`)

- `POST /empresas/create`
  - Body: `EmpresaCreateRequestDTO`
  - Response: `201 Created` com `EmpresaResponseDTO`

- `GET /empresas/{id}`
  - Path param: `id`
  - Response: `200 OK` com `EmpresaResponseDTO`

- `GET /empresas/all`
  - Response: `200 OK` com `List<EmpresaResponseDTO>`

- `DELETE /empresas/{id}`
  - Path param: `id`
  - Response: `204 No Content`

## Equipes (`/equipes`)

- `POST /equipes/create`
  - Body: `EquipeCreateDTO`
  - Response: `201 Created` com `EquipeResponseDTO`

- `GET /equipes/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Response: `200 OK` com `EquipeResponseDTO`

- `GET /equipes/all`
  - Response: `200 OK` com `List<EquipeResponseDTO>`

- [ADICIONADO] `PUT /equipes/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Body: `EquipeUpdateDTO`
  - Regra: ao atualizar `nomeEmpresa`, a pasta root da equipe e atualizada automaticamente para o mesmo nome
  - Response: `200 OK` com `EquipeResponseDTO`

- `GET /equipes/access`
  - Response: `200 OK` com `List<EquipeAccessResponseDTO>`
  - Regra:
    - Usuario comum: retorna equipes em que possui vinculo direto.
    - ADM da empresa: retorna todas as equipes das empresas em que e administrador (`empresa.idAdm = usuario.id`).
  - Campos de resposta por item:
    - `id`
    - `nome`
    - `caminho`

- [ADICIONADO] `GET /equipes/{id}/funcionarios`
  - Path param: `id` numerico (`{id:\d+}`)
  - Response: `200 OK` com `EquipeFuncionariosResponseDTO`
  - Campos principais: `idEquipe` e `funcionarios` (`List<String>`)

- `DELETE /equipes/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Response: `204 No Content`

## Folders (`/folders`)

- `GET /folders/roots`
  - Response: `200 OK` com `List<FolderSummaryDTO>`
  - Regra:
    - Usuario comum: retorna roots das equipes vinculadas diretamente ao usuario.
    - ADM da empresa: retorna roots de todas as equipes das empresas em que e administrador.

- `POST /folders/create`
  - Body: `FolderCreateDTO`
  - Regra:
    - `caminhoEquipe` e obrigatorio.
    - Se `parentId` for informado (pasta filha), `equipeId` e opcional e sera inferido da pasta pai.
    - Se `parentId` nao for informado (pasta de primeiro nivel), `equipeId` e obrigatorio.
    - Se ambos forem informados e divergirem, retorna `400 Bad Request`.
    - `caminhoEquipe` deve ser igual ao caminho configurado da equipe.
    - A pasta e criada fisicamente dentro do caminho da equipe.
    - A operacao principal acontece no filesystem; a validacao continua sendo feita pela equipe dona do path.
  - Response: `201 Created` com `FolderResponseDTO`

- `GET /folders/{id}`
  - Path param: `id`
  - Response: `200 OK` com `FolderResponseDTO`

- `GET /folders/tree/{folderId}`
  - Path param: `folderId`
  - Response: `200 OK` com `FolderTreeNodeDTO`

- `GET /folders/content/{folderId}`
  - Path param: `folderId`
  - Response: `200 OK` com `FolderContentDTO` (somente conteudo direto da pasta)

- [ADICIONADO] `PUT /folders/{id}`
  - Path param: `id` numerico (`{id:\d+}`)
  - Body: `FolderUpdateDTO`
  - Regra: valida duplicidade de nome no mesmo parent/equipe
  - Regra: renomeia a pasta fisica correspondente no filesystem
  - Response: `200 OK` com `FolderResponseDTO`

- `DELETE /folders/{id}`
  - Path param: `id`
  - [MODIFICADO] A exclusao fisica ocorre no disco; o backend move a pasta para area de trash interna
  - Response: `204 No Content` (soft delete)

- `POST /folders/restore/{id}`
  - Path param: `id`
  - [MODIFICADO] A restauracao devolve a pasta do trash interno para o caminho original
  - Response: `200 OK`

- `POST /folders/move`
  - Body: `FolderMoveDTO`
  - Regra: move a pasta fisica correspondente para o novo parent no filesystem
  - Response: `200 OK` com `FolderResponseDTO`

## Arquivos (`/arquivos`)

- `POST /arquivos/upload`
  - Content-Type: `multipart/form-data`
  - Form-data:
    - `folderId` (Integer)
    - `file` (MultipartFile)
  - Response: `201 Created` com `ArquivoUploadResponseDTO`

- `GET /arquivos/{id}`
  - Path param: `id`
  - Response: `200 OK` com `ArquivoResponseDTO`

- [ADICIONADO] `GET /arquivos/by-path`
  - Query param: `path`
  - Response: `200 OK` com `ArquivoResponseDTO`

- `GET /arquivos/by-folder/{folderId}`
  - Path param: `folderId`
  - Response: `200 OK` com `List<ArquivoResponseDTO>`

- `GET /arquivos/download`
  - Query param: `path`
  - Response: `200 OK` com binario do arquivo (`Content-Disposition: attachment`)

- `DELETE /arquivos/{id}`
  - Path param: `id`
  - [MODIFICADO] A exclusao fisica ocorre no disco; o backend resolve o path do arquivo e move para area de trash interna
  - Response: `204 No Content` (soft delete)

- `POST /arquivos/restore/{id}`
  - Path param: `id`
  - Response: `200 OK`

- [ADICIONADO] `PUT /arquivos/{id}/status`
  - Path param: `id`
  - Body: `ArquivoStatusUpdateRequestDTO`
  - Exemplo body:
    ```json
    {
      "statusId": 3
    }
    ```
  - [MODIFICADO] Endpoint publico (nao exige JWT)
  - [MODIFICADO] Regra de negocio atual: controller fixa o alvo em `arquivoId = 2`
  - Response: `200 OK` com `ArquivoResponseDTO`

## Busca IA (`/ia`)

- [ADICIONADO] `POST /ia/search`
  - Integracao com API externa de busca semantica (`http://localhost:8001/search`)
  - Body: `IaSearchRequestDTO`
  - Campos:
    - `description` (String): descricao da busca
    - `limit` (Integer): quantidade maxima de resultados
  - Exemplo request:
    ```json
    {
      "description": "contrato de fornecimento com cláusulas de pagamento",
      "limit": 5
    }
    ```
  - Response: `200 OK` com `IaSearchResponseDTO`
  - Retorna lista de documentos com similaridade e download URL
  - Exemplo response:
    ```json
    {
      "documents": [
        {
          "document_id": 2,
          "arquivo_nome": "contrato.pdf",
          "arquivo_path": "/files/contrato.pdf",
          "max_similarity": 0.87,
          "avg_similarity": 0.75,
          "chunk_count": 12,
          "download_url": "/download/2"
        }
      ]
    }
    ```

## Exemplos rapidos

- Login (publico): `POST http://localhost:8081/usuarios/login`
- Criacao de usuario (protegido): `POST http://localhost:8081/usuarios/create`
- Listar usuarios (protegido): `GET http://localhost:8081/usuarios/all`
- [ADICIONADO] Atualizar usuario (protegido): `PUT http://localhost:8081/usuarios/{id}`
- Equipes acessiveis (publico): `GET http://localhost:8081/equipes/access`
- Upload de arquivo (protegido): `POST http://localhost:8081/arquivos/upload`
- Download de arquivo (protegido): `GET http://localhost:8081/arquivos/download?path=<caminho_absoluto>`
- [ADICIONADO] Alterar status de arquivo (publico): `PUT http://localhost:8081/arquivos/2/status`
- [ADICIONADO] Buscar com IA (protegido): `POST http://localhost:8081/ia/search`

## Regras de acesso por equipe

- Usuario pode pertencer a varias equipes (`idsEquipes`)
- Equipe pode ter varios usuarios
- [MODIFICADO] Endpoints que retornam nomes de usuario (ex.: `GET /equipes/{id}/funcionarios`) retornam apenas usuarios ativos (`ativo = true`).
- Endpoints de pastas/arquivos validam acesso por equipe considerando:
  - vinculo direto do usuario com a equipe; ou
  - heranca de acesso para ADM da empresa (todas as equipes da empresa administrada)
- [MODIFICADO] Excecao: `PUT /arquivos/{id}/status` e publico e nao depende de contexto autenticado.
- Sem pertencimento, a API retorna `403 Forbidden`

## Exemplos de JSON (POST e GET)

### Usuarios

POST `/usuarios/create` (request):
```json
{
  "nome": "Maria Silva",
  "email": "maria@empresa.com",
  "senha": "Senha@123",
  "idsEquipes": [1, 2],
  "admSistema": false
}
```

GET `/usuarios/10` (response):
```json
{
  "id": 10,
  "nome": "Maria Silva",
  "email": "maria@empresa.com",
  "dataCadastro": "2026-04-05",
  "idEquipe": 1,
  "idsEquipes": [1, 2],
  "admSistema": false
}
```

POST `/usuarios/create-new-worker` (request):
```json
{
  "nome": "Joao Lima",
  "email": "joao@empresa.com",
  "senha": "Senha@123",
  "idsEquipes": [2],
  "admSistema": false
}
```

POST `/usuarios/add-to-equipe` (request):
```json
{
  "usuarioId": 10,
  "equipeId": 3
}
```

POST `/usuarios/sync-equipes` (request):
```json
{
  "usuarioId": 10,
  "equipeIds": [1, 3, 5]
}
```

POST `/usuarios/login` (request):
```json
{
  "email": "maria@empresa.com",
  "senha": "Senha@123"
}
```

POST `/usuarios/login` (response):
```json
{
  "id": 10,
  "nome": "Maria Silva",
  "email": "maria@empresa.com",
  "idEquipe": 1,
  "idsEquipes": [1, 2, 3],
  "admSistema": false,
  "token": "<jwt_token>"
}
```

### Empresas

POST `/empresas/create` (request):
```json
{
  "empresa": {
    "nome": "Empresa XPTO",
    "cnpj": "12345678000199"
  },
  "equipe": {
    "nomeEmpresa": "Equipe Comercial"
  },
  "usuario": {
    "nome": "Admin Empresa",
    "email": "admin@xpto.com",
    "senha": "Senha@123"
  }
}
```

GET `/empresas/1` (response):
```json
{
  "id": 1,
  "nome": "Empresa XPTO",
  "cnpj": "12345678000199",
  "dataCadastro": "2026-04-05",
  "idAdm": 7
}
```

### Equipes

POST `/equipes/create` (request):
```json
{
  "nomeEmpresa": "Equipe Financeiro",
  "idUser": 10,
  "caminhoBase": "C:/Users/Ricardo/Downloads/EquipesTCS"
}
```

GET `/equipes/3` (response):
```json
{
  "id": 3,
  "nomeEmpresa": "Equipe Financeiro",
  "idAdm": 7,
  "idUser": 10,
  "idEmpresa": 1,
  "caminhoBase": "C:/Users/Ricardo/Downloads/EquipesTCS/Equipe Financeiro"
}
```

GET `/equipes/access` (response):
```json
[
  {
    "id": 3,
    "nome": "Equipe Financeiro",
    "caminho": "C:/Users/Ricardo/Downloads/EquipesTCS/Equipe Financeiro"
  }
]
```

### Folders

POST `/folders/create` (request):
```json
{
  "nome": "Contratos",
  "parentId": 1,
  "caminhoEquipe": "C:/Users/Ricardo/Downloads/EquipesTCS/Equipe Financeiro"
}
```

GET `/folders/5` (response):
```json
{
  "id": 5,
  "nome": "Contratos",
  "parentId": 1,
  "equipeId": 2,
  "isRoot": false,
  "deleted": false,
  "dataCriacao": "2026-04-05T18:20:10"
}
```

POST `/folders/move` (request):
```json
{
  "folderId": 5,
  "newParentId": 9
}
```

POST `/folders/content` (request):
```json
{
  "path": "C:/Users/Ricardo/Downloads/EquipesTCS/Comercial"
}
```

POST `/folders/content` (response):
```json
{
  "path": "C:/Users/Ricardo/Downloads/EquipesTCS/Comercial",
  "subpastas": [
    {
      "nome": "Contratos",
      "path": "C:/Users/Ricardo/Downloads/EquipesTCS/Comercial/Contratos"
    }
  ],
  "arquivos": [],
  "quantidadePastas": 1,
  "quantidadeArquivos": 0
}
```

GET `/folders/tree/1` (response simplificado):
```json
{
  "id": 1,
  "nome": "ROOT",
  "parentId": null,
  "isRoot": true,
  "subfolders": [
    {
      "id": 5,
      "nome": "Contratos",
      "parentId": 1,
      "isRoot": false,
      "subfolders": [],
      "arquivos": []
    }
  ],
  "arquivos": []
}
```

### Arquivos

POST `/arquivos/upload` (request):
`multipart/form-data` (nao e JSON)
- `folderId`: `5`
- `file`: selecione o arquivo

GET `/arquivos/1` (response):
```json
{
  "id": 1,
  "nome": "contrato.pdf",
  "path": "equipe-2/folder-5/uuid-contrato.pdf",
  "tamanho": 245678,
  "tipo": "application/pdf",
  "folderId": 5,
  "deleted": false,
  "dataUpload": "2026-04-05T18:31:22"
}
```

GET `/arquivos/by-folder/5` (response):
```json
[
  {
    "id": 1,
    "nome": "contrato.pdf",
    "path": "equipe-2/folder-5/uuid-contrato.pdf",
    "tamanho": 245678,
    "tipo": "application/pdf",
    "folderId": 5,
    "deleted": false,
    "dataUpload": "2026-04-05T18:31:22"
  }
]
```

GET `/arquivos/download?path=C:/Users/Ricardo/Downloads/EquipesTCS/Equipe%20Financeiro/Contratos/contrato.pdf` (response):
- Retorna binario do arquivo
- Headers principais:
  - `Content-Type`: tipo do arquivo (ex.: `application/pdf`)
  - `Content-Disposition`: `attachment; filename="contrato.pdf"`
