# Create a blank Google Slides presentation

A distinct per-account grant enables only creation. The app asks for exact title/account approval on every attempt. Disabling this grant stops new Slides creates without disabling Slides reads or other Google integrations. No writes are attempted when the grant is absent or changed during approval.

The request uses the [Slides create endpoint](https://developers.google.com/workspace/slides/api/reference/rest/v1/presentations/create) with the app-scoped `drive.file` OAuth scope and the exact title only. A success must include a valid presentation ID and the title approved. No title or token is persisted in grant storage. The app does not retry an ambiguous create automatically. Check Slides before submitting a new action after an unverified result.

This does not edit slides, choose a destination folder, publish, share, or delete. Validate enabled Google Slides API and Android OAuth registration using a test account before shipping.
