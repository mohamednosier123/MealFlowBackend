# Deploy rules

Written after two outages caused by the same mistake. Read this before any deploy.

## 1. Number a migration from the database, never from the folder

The highest version in `src/main/resources/db/migration/**` is not the highest version the database has applied.
Another module may already own the number, and Flyway then refuses to start the application.

Before writing a migration, ask the database:

```sql
select max(version::int) from flyway_schema_history where success;
```

Number the new migration after that answer. A collision shows up as a crash-looping pod on
`Flyway validate`, not as a migration error, so the log line is easy to misread.

## 2. A failed rollout is rolled back at once

If the new pod does not reach readiness, put the last known good image back immediately, then read the logs:

```bash
oc set image deployment/lawazemna-api api=ghcr.io/<owner>/mealflowbackend:<last-good-sha> -n lawazemna-dev
oc rollout status deployment/lawazemna-api -n lawazemna-dev --timeout=200s
```

Do not wait for a diagnosis while the user's server is down.

## 3. No deploy without an explicit go-ahead

This cluster is the user's own demo server. Building and pushing an image is fine; changing what runs on it
is not, until the person who owns it says so.

## 4. The image tag is the full 40-character SHA

The registry tags images with `${{ github.sha }}`, never a short one. Deploying `:<first-7>` produces a pod that
cannot pull its image, and the service stays down until someone notices. Copy the whole SHA:

```bash
git rev-parse HEAD        # 40 characters, and that is what goes after the colon
```

## 5. Verify with numbers

After a deploy, prove the change on the live API: the endpoint, the before and after values, and the
readiness check. A green build is not proof.
