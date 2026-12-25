# Owner verification procedure

Owner phone contacts are bootstrapped **only** through protected server-side
configuration on the deployed platform. No real phone numbers exist in this
repository, the APK, logs, or seed files (only SHA-256 hashes + last-2-digits
are ever stored/returned by the API).

## Bootstrap (server env only, staging/production host)

1. On the Ubuntu host, in `platform/.env` (mode 0600, never committed), set:
   ```
   OWNER_PHONES=+880XXXXXXXXXX,+880YYYYYYYYYY
   SUPER_ADMIN_EMAIL=...
   SUPER_ADMIN_PASSWORD=...
   ```
2. Run the seed once:
   `docker compose exec backend npm run prisma:seed`
   Contacts are created with status `PENDING_VERIFICATION`.
3. Remove `SUPER_ADMIN_PASSWORD` and `OWNER_PHONES` from `.env` after seeding
   (rotate the admin password via the normal account flow if needed).

## Verification (explicit, never automatic)

A contact is **not** verified by an OTP code alone, and verification never
grants Super Admin rights automatically. To mark a contact VERIFIED:

1. An existing verified owner or a Super Admin confirms out-of-band that the
   number belongs to the platform owner (voice call to the known number, or an
   in-person check) — recorded as the verification note.
2. Preferably also complete a live OTP exchange: as an organization with a
   scoped API key (`otp:send`/`otp:verify`) or via the dashboard, send a code
   to the number and confirm receipt back from the owner. A code existing in
   the system proves only that it was requested — the out-of-band confirmation
   in step 1 is the authorizing act.
3. In Super Admin → Owner contacts, click **Mark verified** for the masked
   number (`+•••NN`). The action, actor, and timestamp land in the immutable
   audit log (`admin.owner_contact.verify`).

## Rules

- Never paste full owner numbers into tickets, chats, commits, or docs.
- Adding a number never auto-verifies it and never changes any user's role.
- SUPER_ADMIN platform role itself is provisioned only by the seed env above
  (or by an existing Super Admin via database role update under change
  control); it is not derived from phone possession.
