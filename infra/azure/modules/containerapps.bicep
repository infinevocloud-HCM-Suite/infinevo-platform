@description('Environment name: dev, uat, prod')
param environment string

@description('Azure region')
param location string = resourceGroup().location

@description('Container Apps Environment ID')
param environmentId string

@description('ACR login server (e.g. crinfinevo.azurecr.io)')
param acrLoginServer string = 'crinfinevo.azurecr.io'

@description('Default starter container image')
param starterImage string = 'mcr.microsoft.com/k8se/quickstart:latest'

@description('Immutable tag of a RELEASE this template declares, e.g. git-1a2b3c4. Empty for an infrastructure-only deploy, which is the normal case - then each app declares whatever currentImages says it is already running. Only a release supplies this.')
param imageTag string = ''

@description('Per-app image references READ FROM THE LIVE APPS, keys app/worker/web/keycloak, each a full reference such as crinfinevo.azurecr.io/infinevo-backend:git-1a2b3c4. Used only when imageTag is empty. deploy.sh fills it from `az containerapp show`; a key that is missing or empty means the app does not exist yet and gets starterImage.')
param currentImages object = {}

@description('Per-app revision name CURRENTLY SERVING 100 percent of traffic, keys app/web/keycloak, each a full revision name such as ca-infinevo-dev-app--0000009. deploy.sh fills it from `az containerapp revision list`. A key that is missing or empty means the app does not exist yet, and the traffic block falls back to latestRevision.')
param trafficRevisions object = {}

@description('CPU allocation per replica (e.g. 0.25, 0.5)')
param cpu string = '0.25'

@description('Memory allocation per replica (e.g. 0.5Gi, 1.0Gi)')
param memory string = '0.5Gi'

@description('Minimum replicas (0 for scale-to-zero in dev/uat, 2 for prod)')
param minReplicas int = 0

@description('Minimum replicas for worker app (defaults to minReplicas, set 0 in dev to save idle cost)')
param workerMinReplicas int = minReplicas

@description('Maximum replicas')
param maxReplicas int = 3

@description('Managed identity IDs and client IDs per role')
param identities object

@description('AzureFrontDoor.Backend IP prefixes (CIDR strings) allowed to reach ingress. deploy.sh resolves them at deploy time from `az network list-service-tags --location centralindia` (W-51 section 2.5). Empty by default - see the comment below')
param frontDoorBackendPrefixes array = []

@description('Tags for the resources')
param tags object = {}

@description('Key Vault name holding application secrets')
param keyVaultName string = 'kv-infinevo-shared'

@description('PostgreSQL Flexible Server FQDN')
param postgresFqdn string = ''

@description('PostgreSQL database name')
param postgresDatabase string = 'infinevo'

@description('Blob service endpoint of the environment storage account, e.g. https://stinfinevodev.blob.core.windows.net/. The document store (W-21) reaches it with the container app managed identity - W-51 forbids account keys - and it resolves to the private endpoint through the privatelink zone. Empty leaves the store unconfigured: uploads answer 503.')
param blobEndpoint string = ''

@description('Queue service endpoint of the environment storage account, e.g. https://stinfinevodev.queue.core.windows.net/. The queue client (W-52.2) reaches it with the container app managed identity - W-51 forbids account keys - and it resolves to the private endpoint through the privatelink zone. Empty leaves the queue unconfigured: delivery falls back to the sweep.')
param queueEndpoint string = ''

@description('Azure Managed Redis host name. Empty leaves Redis unconfigured.')
param redisHost string = ''

@description('Azure Managed Redis port')
param redisPort string = '10000'

@description('Brevo SMTP login for Keycloak mail (W-10.1): the account login shown under Brevo > SMTP & API > SMTP, not an API key name. No default, so every parameter file must state it')
param brevoSmtpLogin string

@description('Brevo validated sender email address for worker and Keycloak notifications')
param brevoSenderEmail string = 'application@infinevocloud.com'

@description('Azure OpenAI endpoint, e.g. https://oai-infinevo-dev.openai.azure.com/ (W-114.2). Empty when main.bicep deployAi is false: the two AI settings are then left out and the backend uses its stub client.')
param aiEndpoint string = ''

@description('Azure OpenAI deployment name the app calls, e.g. gpt-4.1-mini (W-114.2). Empty when deployAi is false.')
param aiDeployment string = ''

@description('Front Door endpoint hostname, bare (ep-infinevo-dev-....azurefd.net). deploy.sh reads it from the live endpoint before the deployment. Empty on a first deployment, when the endpoint does not exist yet; the Front Door settings are then left to deploy.yml.')
param frontDoorHostName string = ''

// Origin protection (W-51 section 2.5). Front Door Standard has no Private Link origin and
// Container Apps ingress has no header-matching rule, so ipSecurityRestrictions is the only
// control the ingress schema offers. Anything not arriving from a Front Door backend address
// is refused at the ingress; W-51 section 5 step 8 asserts a direct hit returns 403.
//
// DEVIATION FROM THE SPEC, and it is a schema limit rather than a choice. Section 2.5 asks
// for `defaultAction: 'Deny'`; no such property exists on Microsoft.App Ingress in ANY api
// version - `az bicep build` rejects it with BCP037, and ARM would ignore it silently, which
// is worse. Container Apps expresses the same thing differently: the rules must be all-Allow
// or all-Deny, and an all-Allow list IS deny-by-default for every address not listed. So the
// deny is implicit in the list below, not a property.
//
// The trap that follows from that: an EMPTY ipSecurityRestrictions list means NO restriction
// at all - ingress fails OPEN, the opposite of what section 2.5 wants at rest. So when no
// prefixes are supplied - the default, and therefore the state of any checkout that has not
// been through deploy.sh - one Allow rule is emitted for 192.0.2.0/24, the RFC 5737 TEST-NET-1
// range, which no real client can hold. Every real request is then denied, Front Door's
// included. That is DELIBERATE and correct: the perimeter fails closed.
//
// Do not "fix" this by dropping the placeholder, by defaulting the parameter to a real prefix,
// or by emptying the list. Supply the prefixes at deploy time instead. A 403 through Front Door
// means deploy.sh did not resolve the service tag, not that this block is wrong.
//
// The boundary is an IP boundary, not authentication - anything egressing from a Front Door
// backend address satisfies it. X-Azure-FDID validation in application code is W-57.
var noFrontDoorPrefixes = empty(frontDoorBackendPrefixes)
var ingressAllowPrefixes = noFrontDoorPrefixes ? [ '192.0.2.0/24' ] : frontDoorBackendPrefixes

var frontDoorIngressRules = [for (prefix, i) in ingressAllowPrefixes: {
  name: noFrontDoorPrefixes ? 'DenyAllPlaceholder' : 'AllowFrontDoorBackend${i}'
  description: noFrontDoorPrefixes ? 'No Front Door prefixes supplied - unroutable range keeps ingress closed' : 'AzureFrontDoor.Backend service tag prefix, resolved at deploy time'
  ipAddressRange: prefix
  action: 'Allow'
}]

// ── What this template owns, and what it does NOT (W-54, round-3 findings F-1/F-8) ──
// The pipeline owns the running image and the traffic weights; this template owns the
// shape of the apps. Bicep cannot express "leave the image as it is" - `image` is a
// required property - so the template has to name SOME image on every run.
//
// THE PREVIOUS ANSWER WAS WRONG, and it was wrong about the environment rather than
// about Bicep. It defaulted revisionSuffix to 'base' and pinned traffic to
// `<app>--base`, arguing that a redeploy would be rejected because that name was already
// taken. It is not taken: `az containerapp revision list -n ca-infinevo-dev-app -g
// rg-infinevo-dev` returns ca-infinevo-dev-app--uri53zv and ca-infinevo-dev-app--0000009
// and nothing else, on 2026-09-22, because no template before this one set a suffix at
// all. So the next deploy would have created `--base` on the starter image and handed it
// 100 percent. Checked again this round, against the live apps, not against the template.
//
// WHAT IT DOES NOW - read this as the contract, there is no hidden third case:
//
//   imageTag EMPTY (an infrastructure-only deploy - deploy.sh, infra.yml, a hand run):
//     * each app declares the image currentImages says it is running RIGHT NOW, which
//       deploy.sh reads from the live app immediately before the deployment. Not the
//       starter image. starterImage is used only where currentImages has no entry, which
//       means the app does not exist yet.
//     * the traffic block pins 100 percent to trafficRevisions.<app>, the revision name
//       that is serving right now, also read live. Where there is no entry it falls back
//       to latestRevision, which is what a brand-new app needs.
//     * NO `revisionSuffix` is declared. The template never names a revision it creates,
//       so it can never collide with a pipeline-created name and never has to guess one.
//
//   imageTag SUPPLIED (a release): all four apps declare that one tag. Traffic still
//     follows trafficRevisions, so Bicep promotes nothing by itself - deploy.yml's shift
//     job moves the weight by name after the health gate (spec section 9 items 7 and 8).
//
// WHAT IS AND IS NOT GUARANTEED, stated plainly because the last three comments in this
// file overclaimed. Guaranteed: an infrastructure-only deploy never changes which IMAGE
// runs and never moves the 100 percent weight off the revision that holds it. NOT
// guaranteed: that no new revision is created. Any change to a template-scoped property -
// a probe, cpu, memory, and W-56's `env` block - makes ARM mint a new revision. That
// revision runs the SAME image and is born at 0 percent because the weight is pinned to
// the old one by name. Under activeRevisionsMode 'Multiple' the old revision keeps
// serving. That is the intended behaviour of a declarative deploy, not drift.
//
// W-56 adds `env` blocks here, and the pipeline must keep off them for the same reason:
// `az containerapp update --set-env-vars` MERGES, a Bicep deployment REPLACES.
// The app names below are written out in full at every use rather than held in a var, so
// that the per-app awk range in spec section 5 check 3 still brackets exactly one resource.
//
// One tag across all four images on the release path, which is spec section 5 check 12:
// one build, never rebuilt per app. The repository names are the ones the build job
// pushes (.github/workflows/deploy.yml, `az acr build --image`).
var releaseBackendImage = '${acrLoginServer}/infinevo-backend:${imageTag}'
var releaseFrontendImage = '${acrLoginServer}/infinevo-frontend:${imageTag}'
var releaseKeycloakImage = '${acrLoginServer}/infinevo-keycloak:${imageTag}'

// `.?` with a `??` fallback, not plain member access: a key that is absent - which is what
// an app that does not exist yet looks like - would otherwise fail at deployment time.
// The `?? ''` matters as much as the `.?`: `??` only catches null, so the empty() tests
// below are what catch a key present but blank, which is what `az ... -o tsv` returns for
// an app it could not read.
var liveAppImage = currentImages.?app ?? ''
var liveWorkerImage = currentImages.?worker ?? ''
var liveWebImage = currentImages.?web ?? ''
var liveKeycloakImage = currentImages.?keycloak ?? ''

var appImage = empty(imageTag) ? (empty(liveAppImage) ? starterImage : liveAppImage) : releaseBackendImage
var workerImage = empty(imageTag) ? (empty(liveWorkerImage) ? starterImage : liveWorkerImage) : releaseBackendImage
var webImage = empty(imageTag) ? (empty(liveWebImage) ? starterImage : liveWebImage) : releaseFrontendImage
var keycloakImage = empty(imageTag) ? (empty(liveKeycloakImage) ? starterImage : liveKeycloakImage) : releaseKeycloakImage

// One traffic entry per ingress app, pinned by name to the revision that already holds the
// weight. `latestRevision: true` only where no such revision was supplied - a first
// deployment, where the single revision this template creates must take the traffic or the
// app answers nothing. Never a way for a later revision to take traffic unasked.
var livePinApp = trafficRevisions.?app ?? ''
var livePinWeb = trafficRevisions.?web ?? ''
var livePinKeycloak = trafficRevisions.?keycloak ?? ''

var appTrafficBlock = empty(livePinApp)
  ? [ { weight: 100, latestRevision: true } ]
  : [ { revisionName: livePinApp, weight: 100, latestRevision: false } ]
var webTrafficBlock = empty(livePinWeb)
  ? [ { weight: 100, latestRevision: true } ]
  : [ { revisionName: livePinWeb, weight: 100, latestRevision: false } ]
var keycloakTrafficBlock = empty(livePinKeycloak)
  ? [ { weight: 100, latestRevision: true } ]
  : [ { revisionName: livePinKeycloak, weight: 100, latestRevision: false } ]

// Database JDBC connection strings for application, worker, and keycloak
var jdbcUrl = empty(postgresFqdn) ? '' : 'jdbc:postgresql://${postgresFqdn}:5432/${postgresDatabase}?sslmode=require'
var keycloakJdbcUrl = empty(postgresFqdn) ? '' : 'jdbc:postgresql://${postgresFqdn}:5432/keycloak?sslmode=require'

var redisEnv = empty(redisHost) ? [] : [
  {
    name: 'SPRING_DATA_REDIS_HOST'
    value: redisHost
  }
  {
    name: 'SPRING_DATA_REDIS_PORT'
    value: redisPort
  }
  {
    name: 'SPRING_DATA_REDIS_SSL_ENABLED'
    value: 'true'
  }
  {
    name: 'SPRING_DATA_REDIS_PASSWORD'
    secretRef: 'redis-password'
  }
]

// W-114.2: the AI helper's two settings, read by Spring as infinevo.ai.endpoint and
// infinevo.ai.deployment. App container only - the worker never calls the model and holds
// no role on it. Left out entirely, not set to '', when no endpoint is supplied, so with
// deployAi false the app's env list is exactly what it was before this ticket. Sign-in is
// by the identity AZURE_CLIENT_ID already names; there is no key to pass.
var aiEnv = empty(aiEndpoint) ? [] : [
  {
    name: 'INFINEVO_AI_ENDPOINT'
    value: aiEndpoint
  }
  {
    name: 'INFINEVO_AI_DEPLOYMENT'
    value: aiDeployment
  }
]

// ── The settings deploy.yml also sets (deploy.yml, "Create the new revisions") ──
// A Bicep deployment REPLACES each container's env list. Until 2026-10-21 these settings
// lived only in deploy.yml, so any hand run of deploy.sh wrote containers without them.
// On 2026-10-19 that left the worker - activeRevisionsMode Single, so its new revision
// takes over at once - crash-looping on a missing KEYCLOAK_JWK_SET_URI for two days, and
// minted app and keycloak revisions that could not start. Declaring them here with the
// same values deploy.yml uses means a Bicep run keeps them; deploy.yml's
// `--set-env-vars` merge writes the same values, so the two cannot disagree.
var frontDoorUrl = 'https://${frontDoorHostName}'
var hasFrontDoorHost = !empty(frontDoorHostName)

var appReleaseEnv = concat([
  { name: 'INFINEVO_ROLE', value: 'app' }
  { name: 'MANAGEMENT_HEALTH_REDIS_ENABLED', value: 'false' }
], hasFrontDoorHost ? [
  { name: 'KEYCLOAK_ISSUER_URI', value: '${frontDoorUrl}/auth/realms/infinevo' }
  { name: 'KEYCLOAK_JWK_SET_URI', value: '${frontDoorUrl}/auth/realms/infinevo/protocol/openid-connect/certs' }
  { name: 'KEYCLOAK_ADMIN_URL', value: '${frontDoorUrl}/auth' }
  { name: 'INVITATION_LINK_BASE_URL', value: '${frontDoorUrl}/invitations/accept' }
  { name: 'PAYSLIP_LINK_BASE_URL', value: '${frontDoorUrl}/public/payslips' }
  { name: 'APPROVAL_EMAIL_ACTION_BASE_URL', value: '${frontDoorUrl}/approvals/email-action' }
  { name: 'APPROVAL_PORTAL_BASE_URL', value: '${frontDoorUrl}/approvals' }
] : [])

var workerReleaseEnv = concat([
  { name: 'INFINEVO_ROLE', value: 'worker' }
  { name: 'MANAGEMENT_HEALTH_REDIS_ENABLED', value: 'false' }
], hasFrontDoorHost ? [
  { name: 'KEYCLOAK_ISSUER_URI', value: '${frontDoorUrl}/auth/realms/infinevo' }
  { name: 'KEYCLOAK_JWK_SET_URI', value: '${frontDoorUrl}/auth/realms/infinevo/protocol/openid-connect/certs' }
  { name: 'PAYSLIP_LINK_BASE_URL', value: '${frontDoorUrl}/public/payslips' }
  { name: 'APPROVAL_EMAIL_ACTION_BASE_URL', value: '${frontDoorUrl}/approvals/email-action' }
  { name: 'APPROVAL_PORTAL_BASE_URL', value: '${frontDoorUrl}/approvals' }
  { name: 'DOCUMENT_LINK_BASE_URL', value: '${frontDoorUrl}/api/v1/documents/download' }
] : [])

var webReleaseEnv = concat([
  { name: 'KEYCLOAK_REALM', value: 'infinevo' }
  { name: 'KEYCLOAK_CLIENT_ID', value: 'infinevo-web' }
], hasFrontDoorHost ? [
  { name: 'API_BASE_URL', value: '${frontDoorUrl}/api' }
  { name: 'KEYCLOAK_URL', value: '${frontDoorUrl}/auth' }
] : [])

// KC_HOSTNAME is the BARE host on Keycloak 25 hostname v1 (deploy.yml, review F-21).
var keycloakReleaseEnv = hasFrontDoorHost ? [
  { name: 'KC_HOSTNAME', value: frontDoorHostName }
  { name: 'KC_HOSTNAME_STRICT_HTTPS', value: 'true' }
  { name: 'KC_WEB_ORIGIN', value: frontDoorUrl }
] : []

// 1. Container App: app (Backend API)
resource appContainerApp 'Microsoft.App/containerApps@2024-03-01' = {
  name: 'ca-infinevo-${environment}-app'
  location: location
  tags: tags
  identity: {
    type: 'UserAssigned'
    userAssignedIdentities: {
      '${identities.app.id}': {}
    }
  }
  properties: {
    managedEnvironmentId: environmentId
    configuration: {
      // 'Multiple', not 'Single' (W-54, review finding F-9). 05-azure-architecture.md:128-130
      // requires the new revision to start ALONGSIDE the old one, take traffic only once it
      // is healthy, and roll back by shifting traffic back in seconds. Under 'Single' the
      // old revision is deactivated the moment the new one is created, so there is nothing
      // to shift to and rollback becomes a redeploy. Every app WITH ingress carries this;
      // the worker does not, because it has no traffic (see its comment).
      activeRevisionsMode: 'Multiple'
      ingress: {
        external: true
        targetPort: 8080
        transport: 'auto'
        allowInsecure: false
        ipSecurityRestrictions: frontDoorIngressRules
        // PINNED BY NAME, NOT latestRevision (W-54 round-2 finding F-5, corrected in
        // round 3 by F-1). Under activeRevisionsMode 'Multiple' a traffic entry written
        // `latestRevision: true` re-points itself to whichever revision was created last,
        // the instant it is created. A revision that `az containerapp update` creates in
        // the release job would therefore hold 100 percent of traffic BEFORE the health
        // job has looked at it - the health gate bypassed, spec section 9 items 7 and 8
        // failed.
        //
        // The name now comes from the live app rather than from a guessed suffix: see the
        // contract at the top of this file. The weight stays where it already is, a new
        // revision is born at 0 percent, and deploy.yml's shift job is the only thing that
        // moves it - after health passes, by name. Rollback re-points it by name too.
        traffic: appTrafficBlock
      }
      secrets: [
        {
          name: 'brevo-api-key'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/brevo-api-key'
          identity: identities.app.id
        }
        {
          name: 'jwt-signing-secret'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/jwt-signing-secret'
          identity: identities.app.id
        }
        {
          name: 'keycloak-client-secret'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/keycloak-client-secret'
          identity: identities.app.id
        }
        {
          name: 'psql-app-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/psql-app-pw'
          identity: identities.app.id
        }
        {
          name: 'redis-password'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/redis-password'
          identity: identities.app.id
        }
        // W-21: the key that signs document links. The app refuses to start without it -
        // there is no default, because the legacy payslip link had one and every link it
        // signed was forgeable. Seeded by deploy.sh with the other platform secrets.
        {
          name: 'document-link-secret'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/document-link-secret'
          identity: identities.app.id
        }
        // W-24.2: invitation acceptance creates the invitee's Keycloak user through the
        // admin API, so the app needs the same admin password the keycloak container
        // below is started with. One Key Vault secret, read by both.
        {
          name: 'keycloak-admin-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/keycloak-admin-pw'
          identity: identities.app.id
        }
      ]
      registries: [
        {
          server: acrLoginServer
          identity: identities.app.id
        }
      ]
    }
    // No `revisionSuffix`. ARM derives one from the template hash, so an unchanged
    // template creates no revision at all and a changed one gets a fresh name that cannot
    // collide with the `git-<sha>` suffixes deploy.yml uses.
    template: {
      containers: [
        {
          name: 'app'
          image: appImage
          // Database credentials and configuration for the backend web app.
          // Connects to PostgreSQL Flexible Server over the private endpoint (10.10.3.7).
          resources: {
            cpu: json(cpu)
            memory: memory
          }
          env: concat([
            {
              name: 'DB_URL'
              value: jdbcUrl
            }
            {
              name: 'DB_USERNAME'
              value: 'app_user'
            }
            {
              name: 'BREVO_API_KEY'
              secretRef: 'brevo-api-key'
            }
            {
              name: 'JWT_SIGNING_SECRET'
              secretRef: 'jwt-signing-secret'
            }
            {
              name: 'KEYCLOAK_CLIENT_SECRET'
              secretRef: 'keycloak-client-secret'
            }
            {
              name: 'DB_PASSWORD'
              secretRef: 'psql-app-pw'
            }
            {
              name: 'DOCUMENT_LINK_SECRET'
              secretRef: 'document-link-secret'
            }
            // W-24.2, W-36.2: KEYCLOAK_ADMIN_URL, INVITATION_LINK_BASE_URL and
            // PAYSLIP_LINK_BASE_URL are Front Door addresses - in appReleaseEnv above, and
            // set by deploy.yml too.
            {
              name: 'KEYCLOAK_ADMIN_USERNAME'
              value: 'admin'
            }
            {
              name: 'KEYCLOAK_ADMIN_PASSWORD'
              secretRef: 'keycloak-admin-pw'
            }
            // W-21 D5: the document store reaches Blob with this app's user-assigned identity,
            // which already holds Storage Blob Data Contributor (rbac.bicep, W-51 3f row 2).
            // AZURE_CLIENT_ID names which identity - the app carries only one, but the SDK
            // cannot guess a user-assigned identity. No key and no connection string.
            {
              name: 'DOCUMENT_BLOB_ENDPOINT'
              value: blobEndpoint
            }
            // W-52.2: the queue client reaches Storage Queue with this app's user-assigned
            // identity, which holds Storage Queue Data Message Sender (rbac.bicep:113-118).
            // AZURE_CLIENT_ID names which identity. No key and no connection string.
            {
              name: 'AZURE_STORAGE_QUEUE_ENDPOINT'
              value: queueEndpoint
            }
            {
              name: 'AZURE_CLIENT_ID'
              value: identities.app.clientId
            }
            {
              name: 'BREVO_FROM_EMAIL'
              value: brevoSenderEmail
            }
          ], redisEnv, appReleaseEnv, aiEnv)
          probes: [
            {
              type: 'Liveness'
              httpGet: {
                path: '/actuator/health/liveness'
                port: 8080
              }
              initialDelaySeconds: 10
              periodSeconds: 15
            }
          ]
        }
      ]
      scale: {
        minReplicas: minReplicas
        maxReplicas: maxReplicas
      }
    }
  }
}

// 2. Container App: worker (Background Queue Processor, No Ingress)
resource workerContainerApp 'Microsoft.App/containerApps@2024-03-01' = {
  name: 'ca-infinevo-${environment}-worker'
  location: location
  tags: tags
  identity: {
    type: 'UserAssigned'
    userAssignedIdentities: {
      '${identities.worker.id}': {}
    }
  }
  properties: {
    managedEnvironmentId: environmentId
    configuration: {
      // STAYS 'Single', deliberately (W-54). The other three moved to 'Multiple' so traffic
      // can be shifted onto a healthy new revision and shifted back to roll back. This app
      // has no ingress and therefore no traffic to weight, so 'Multiple' would only leave
      // two consumers of the same queue running at once on every deploy.
      activeRevisionsMode: 'Single'
      // No ingress block, and so no ipSecurityRestrictions: the worker is a queue consumer
      // with no inbound surface at all. W-51 section 3b says "all four ingress blocks", but
      // there are three - this app has never had one (W-50). Nothing to restrict here.
      secrets: [
        {
          name: 'brevo-api-key'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/brevo-api-key'
          identity: identities.worker.id
        }
        {
          name: 'psql-worker-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/psql-worker-pw'
          identity: identities.worker.id
        }
        {
          name: 'redis-password'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/redis-password'
          identity: identities.worker.id
        }
        // W-21: the worker builds the document link signer too - it scans com.infinevo - and
        // refuses to start without the key. It will sign the emailed links of W-23.2 and W-36.
        {
          name: 'document-link-secret'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/document-link-secret'
          identity: identities.worker.id
        }
        // W-22.2: the retention sweep's own pool, retention_user - the only role allowed to delete
        // audit rows and notifications. W-23.2: report rows are read as readonly_user.
        // The worker refuses to start without either password.
        {
          name: 'psql-retention-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/psql-retention-pw'
          identity: identities.worker.id
        }
        {
          name: 'psql-readonly-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/psql-readonly-pw'
          identity: identities.worker.id
        }
      ]
      registries: [
        {
          server: acrLoginServer
          identity: identities.worker.id
        }
      ]
    }
    template: {
      containers: [
        {
          name: 'worker'
          image: workerImage
          // Database credentials and configuration for the backend worker.
          // Connects to PostgreSQL Flexible Server over the private endpoint (10.10.3.7).
          resources: {
            cpu: json(cpu)
            memory: memory
          }
          env: concat([
            {
              name: 'DB_URL'
              value: jdbcUrl
            }
            {
              name: 'DB_USERNAME'
              value: 'worker_user'
            }
            {
              name: 'BREVO_API_KEY'
              secretRef: 'brevo-api-key'
            }
            {
              name: 'DB_PASSWORD'
              secretRef: 'psql-worker-pw'
            }
            {
              name: 'DOCUMENT_LINK_SECRET'
              secretRef: 'document-link-secret'
            }
            // The two extra pools reuse DB_URL; only the role and its password differ.
            {
              name: 'RETENTION_DB_USERNAME'
              value: 'retention_user'
            }
            {
              name: 'RETENTION_DB_PASSWORD'
              secretRef: 'psql-retention-pw'
            }
            {
              name: 'REPORT_READ_DB_USERNAME'
              value: 'readonly_user'
            }
            {
              name: 'REPORT_READ_DB_PASSWORD'
              secretRef: 'psql-readonly-pw'
            }
            // W-21 D5, as for the app: Blob through the worker's own identity, which holds
            // Storage Blob Data Contributor too (W-51 3f row 5).
            {
              name: 'DOCUMENT_BLOB_ENDPOINT'
              value: blobEndpoint
            }
            // W-52.2: the worker reaches Storage Queue with its own user-assigned identity,
            // which holds Storage Queue Data Message Processor (rbac.bicep:120-125).
            // AZURE_CLIENT_ID names which identity. No key and no connection string.
            {
              name: 'AZURE_STORAGE_QUEUE_ENDPOINT'
              value: queueEndpoint
            }
            {
              name: 'AZURE_CLIENT_ID'
              value: identities.worker.clientId
            }
            {
              name: 'BREVO_FROM_EMAIL'
              value: brevoSenderEmail
            }
          ], redisEnv, workerReleaseEnv)
        }
      ]
      scale: {
        minReplicas: workerMinReplicas
        maxReplicas: maxReplicas
      }
    }
  }
}

// 3. Container App: web (Frontend SPA)
resource webContainerApp 'Microsoft.App/containerApps@2024-03-01' = {
  name: 'ca-infinevo-${environment}-web'
  location: location
  tags: tags
  identity: {
    type: 'UserAssigned'
    userAssignedIdentities: {
      '${identities.web.id}': {}
    }
  }
  properties: {
    managedEnvironmentId: environmentId
    configuration: {
      // 'Multiple' for the same reason as the app — see the comment there (W-54, F-9).
      activeRevisionsMode: 'Multiple'
      secrets: []
      ingress: {
        external: true
        // 8080, not 80 (W-54, review finding F-7). nginx in the frontend image listens on
        // 8080 — infra/docker/nginx/default.conf:11 — because the container runs as a
        // non-root user and cannot bind a privileged port. The previous pipeline papered
        // over this with a runtime `az containerapp ingress update --target-port 8080`,
        // which is drift the next `az deployment` reverts. Corrected at the source; the
        // pipeline sets no ingress property.
        targetPort: 8080
        transport: 'auto'
        allowInsecure: false
        ipSecurityRestrictions: frontDoorIngressRules
        // Pinned by name for the same reason as the app - see the comment there (F-5).
        traffic: webTrafficBlock
      }
      registries: [
        {
          server: acrLoginServer
          identity: identities.web.id
        }
      ]
    }
    // No `revisionSuffix`, same reason as the app above.
    template: {
      containers: [
        {
          name: 'web'
          image: webImage
          // The frontend entrypoint needs API_BASE_URL, KEYCLOAK_URL, KEYCLOAK_REALM and
          // KEYCLOAK_CLIENT_ID (infra/docker/frontend-entrypoint.sh). deploy.yml's release
          // job sets all four; webReleaseEnv declares the same values so a Bicep run keeps
          // them. No secret-backed variable here.
          env: webReleaseEnv
          resources: {
            cpu: json(cpu)
            memory: memory
          }
          probes: [
            {
              type: 'Liveness'
              httpGet: {
                path: '/'
                // 8080, matching the listen directive and the ingress targetPort above.
                port: 8080
              }
              initialDelaySeconds: 5
              periodSeconds: 15
            }
          ]
        }
      ]
      scale: {
        minReplicas: minReplicas
        maxReplicas: maxReplicas
      }
    }
  }
}

// 4. Container App: keycloak (Identity Provider)
resource keycloakContainerApp 'Microsoft.App/containerApps@2024-03-01' = {
  name: 'ca-infinevo-${environment}-keycloak'
  location: location
  tags: tags
  identity: {
    type: 'UserAssigned'
    userAssignedIdentities: {
      '${identities.keycloak.id}': {}
    }
  }
  properties: {
    managedEnvironmentId: environmentId
    configuration: {
      // 'Multiple' for the same reason as the app — see the comment there (W-54, F-9).
      activeRevisionsMode: 'Multiple'
      ingress: {
        external: true
        targetPort: 8080
        transport: 'auto'
        allowInsecure: false
        ipSecurityRestrictions: frontDoorIngressRules
        // Pinned by name for the same reason as the app - see the comment there (F-5).
        traffic: keycloakTrafficBlock
      }
      secrets: [
        {
          name: 'keycloak-admin-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/keycloak-admin-pw'
          identity: identities.keycloak.id
        }
        {
          name: 'psql-keycloak-pw'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/psql-keycloak-pw'
          identity: identities.keycloak.id
        }
        {
          name: 'brevo-smtp-key'
          keyVaultUrl: 'https://${keyVaultName}${az.environment().suffixes.keyvaultDns}/secrets/brevo-smtp-key'
          identity: identities.keycloak.id
        }
      ]
      registries: [
        {
          server: acrLoginServer
          identity: identities.keycloak.id
        }
      ]
    }
    // No `revisionSuffix`, same reason as the app above.
    template: {
      containers: [
        {
          name: 'keycloak'
          image: keycloakImage
          // Database credentials and configuration for Keycloak.
          // Connects to PostgreSQL Flexible Server keycloak database over private endpoint.
          resources: {
            cpu: json(cpu)
            memory: memory
          }
          env: concat([
            {
              name: 'KC_DB_URL'
              value: keycloakJdbcUrl
            }
            {
              name: 'KC_DB_USERNAME'
              value: 'keycloak_user'
            }
            {
              name: 'KEYCLOAK_ADMIN'
              value: 'admin'
            }
            {
              name: 'KEYCLOAK_ADMIN_PASSWORD'
              secretRef: 'keycloak-admin-pw'
            }
            {
              name: 'KC_DB_PASSWORD'
              secretRef: 'psql-keycloak-pw'
            }
            {
              name: 'KC_DB_POOL_INITIAL_SIZE'
              value: '2'
            }
            {
              name: 'KC_DB_POOL_MIN_SIZE'
              value: '2'
            }
            {
              name: 'KC_DB_POOL_MAX_SIZE'
              value: '5'
            }
            {
              name: 'KC_SMTP_HOST'
              value: 'smtp-relay.brevo.com'
            }
            {
              name: 'KC_SMTP_PORT'
              value: '587'
            }
            {
              name: 'KC_SMTP_USER'
              value: brevoSmtpLogin
            }
            {
              name: 'KC_SMTP_FROM'
              value: brevoSenderEmail
            }
            {
              name: 'KC_SMTP_PASSWORD'
              secretRef: 'brevo-smtp-key'
            }
          ], keycloakReleaseEnv)
          // ON PORT 9000, NOT THE INGRESS PORT (W-54 round-2 finding F-20). The image bakes
          // KC_HTTP_RELATIVE_PATH=/auth at build time (infra/docker/keycloak.Dockerfile:47),
          // so '/' on 8080 - what this probe used to ask for - is now a 404 and the
          // container would restart-loop for ever on a perfectly healthy Keycloak.
          //
          // The management interface is pinned to the root regardless of the public prefix
          // (KC_HTTP_MANAGEMENT_RELATIVE_PATH=/, keycloak.Dockerfile:53) and health is
          // enabled (:31, :77), so /health/* on 9000 is the one target that does not move
          // when the public routing does. Port 9000 is EXPOSEd (:94) and has no ingress:
          // the probe is executed against the container, not through ingress, so a probe
          // port differing from ingress targetPort is legitimate and stays private.
          //
          // Liveness asks /health/live, not /health/ready: readiness includes the database,
          // and a liveness probe on it turns a brief Postgres blip into a restart loop.
          // Readiness is a separate probe below, and it is the one that gates traffic - and
          // therefore what deploy.yml's health job observes on the new revision.
          //
          // SLOW START IS EXPRESSED IN THE DELAY AND THE PERIOD, NOT IN failureThreshold
          // (W-54 round-3 finding F-2). This block used to carry failureThreshold: 30.
          // Microsoft.App constrains it to 1..10, so ARM would have REJECTED the whole
          // deployment at PUT time; `az bicep build` cannot see it because ARM does not
          // range-check values at compile time. The documented limits on every field of
          // ContainerAppProbe, and every value below is inside them:
          //   failureThreshold  1..10  (default 3)   initialDelaySeconds  1..60
          //   periodSeconds     1..240 (default 10)  successThreshold     1..10
          //   timeoutSeconds    1..240 (default 1)   terminationGracePeriod 0..3600
          // Liveness tolerates 60 + 10 x 30 = 360s before the first restart, which is the
          // grace the old failureThreshold was reaching for, and gets it legally.
          // Readiness only marks the replica out of rotation and keeps probing for ever,
          // so it needs no long threshold at all.
          probes: [
            {
              type: 'Liveness'
              httpGet: {
                path: '/health/live'
                port: 9000
              }
              initialDelaySeconds: 60
              periodSeconds: 30
              failureThreshold: 10
            }
            {
              type: 'Readiness'
              httpGet: {
                path: '/health/ready'
                port: 9000
              }
              initialDelaySeconds: 10
              periodSeconds: 10
              failureThreshold: 10
            }
          ]
        }
      ]
      // Keycloak standalone mode requires 1 replica to prevent session fragmentation across unclustered Infinispan in-memory caches.
      scale: {
        minReplicas: 1
        maxReplicas: 1
      }
    }
  }
}

output appName string = appContainerApp.name
output appId string = appContainerApp.id
output appFqdn string = appContainerApp.properties.configuration.ingress.fqdn

output workerName string = workerContainerApp.name
output workerId string = workerContainerApp.id

output webName string = webContainerApp.name
output webId string = webContainerApp.id
output webFqdn string = webContainerApp.properties.configuration.ingress.fqdn

output keycloakName string = keycloakContainerApp.name
output keycloakId string = keycloakContainerApp.id
output keycloakFqdn string = keycloakContainerApp.properties.configuration.ingress.fqdn
