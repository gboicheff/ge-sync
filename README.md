# ![GE Sync icon](icon.png) GE Sync

Send your Grand Exchange offers and trades to a compatible receiver you choose. GE Sync sends ordered changes and slot snapshots, so a sale and collection between two snapshots can still appear in your history. It never places, edits or collects offers.

Sync starts off. There is no default server. All plugin features and the included reference receiver are free to use without a website account.

**Developer preview** · GE Sync has not yet been submitted to the RuneLite Plugin Hub.

[Test without RuneLite](#build-and-test-without-a-game) · [Protocol and accuracy](PROTOCOL.md) · [Privacy](#privacy)

## Set up

For manual development, use a JDK 17 and the Gradle wrapper below. Only the player should run `./gradlew run` to open a developer client and handle login. Leave the regular installation alone. After any future Hub approval, search for **GE Sync** in the Plugin Hub and review its warning before installation.

1. Enable GE Sync in RuneLite. Log in and open the **GE Sync** sidebar (gold coin with teal arrows). Check the detected character. No username entry is needed.
2. Copy a private connection code from your receiver. Paste it into the sidebar and select **Enable syncing**.
3. Verify the character and receiver, then select **Confirm syncing**. Allow five eligible game ticks after settings load. Wait for **Synced** before trading.
4. To change receivers, choose **Disconnect** and pair again.

A new character starts idle. Each has separate settings within the current RuneLite profile. Changing characters cancels the previous sender. Returning to a configured character resumes its own connection. Use a different key and a separate history for each character. The reference receiver supports one character per instance. A website link also accepts one writer.

## Try the free receiver

Run `node receiver.cjs` on a trusted single-user machine with Node.js 22+. Visit [the local dashboard](http://127.0.0.1:3019), click **Copy connection code** and check that the receiver is `127.0.0.1:3019`. The receiver needs no package install. It shows slots, recent trades and a JSON download with up to 5,000 recognized trades per economy. **Anyone with local access to the listener can read the page, key and history.** Never expose or tunnel it. Stopping the process clears history and rotates the key on the next start. Save the download first.

Other receivers can construct a code using the [open format](PROTOCOL.md). It contains a private write key and a destination, works without a central pairing service and should be treated like a password. Clear your clipboard after setup.

## Privacy

- Sending requires confirmation. This plugin sends only the [documented GE packets](PROTOCOL.md) and bearer key to the configured receiver. It sees your IP, normal HTTP metadata including RuneLite user agent, random stream ID, economy, sequencing, timestamps, slots, offer states, item IDs, prices, quantities and cumulative GP. All GE activity, including personal purchases, is included. A linked receiver can associate it with your profile.
- No character name or account hash in the packet. No game credentials, bank, chat, inventory, screenshots, advertising or analytics. The sidebar shows the display name. A digest of the RuneLite account hash selects settings and binds queues locally. The connection code is stored in a plaintext `connection-<digest>.txt` file under `~/.runelite/plugin-data/ge-sync/`, scoped by character and RuneLite profile ID. GE Sync does not write it to RuneLite configuration. Anyone who can read the file or its backups can use the key. Disconnect to remove the saved key on this computer and revoke it at the receiver. Never paste a password or game login token.
- The retry queue holds up to 64 pending packets in plaintext. Acknowledged packets leave the queue. Only the receiver keeps trade history. A folder named with the key's SHA-256 digest contains a writer lock, a binding digest and the queue. Sending resumes for the same configuration when that character returns. Disconnecting stops new capture. Already captured data may finish writing and in-flight requests may already have arrived.
- To disconnect, select Disconnect and revoke the key with the receiver. Its retention and deletion rules apply separately. To remove local records close the client yourself and remove the relevant files from this plugin's directory. Deleting pending data forfeits delivery. Never share a settings export or pending packets publicly.

## Troubleshooting

| Sidebar | What to do |
|---|---|
| Idle or waiting | Check the displayed character, supported world, connection and login. Allow five ticks. |
| Retrying | Check connectivity or rate limits. Leave the same key and receiver in place. |
| Paused after 401/403 or 409 | Check key permissions or conflicting imports/writers. Resolve conflicts, disconnect and reconnect with a valid code. A new key starts a separate queue. |
| Other HTTP status | Confirm the URL accepts POST without redirects and returns exactly 204. For 400 check clock, schema and queue age. |
| Disk error or full queue | Restore storage or receiver availability and restart the plugin. Back up pending files first. For irrecoverable or expired packets, disable the plugin, archive the affected queue outside the directory and restart with a fresh baseline. History can be incomplete. |

Capture stops while syncing is paused. The plugin cannot recover events it never observed. Never assume that a successful sync means complete trade history or exact profit.

## Build and test without a game

Use JDK 17, Node.js 22+ and the included Gradle wrapper (Windows uses gradlew.bat). The standard Java build targets release 11 and resolves RuneLite latest.release. Neither check starts a client.

```sh
./gradlew clean build
node --test receiver.test.cjs
./gradlew -q fixture
```

The fixture prints three synthetic packets with two trades for item 565, a purchase of two for 399 GP and a sale of two for 6,000,000,001 GP. The unusually large value tests precision. The receiver runs separately from the plugin.

See [manual checks](MANUAL.md) and [license](LICENSE).

## Maintainer disclosure

I maintain GE Sync and also develop OSRS Margins, a website with a compatible receiver. Its code keeps 5,000 imported trades on Free and 50,000 on Plus, including synced trades. It also defines paid analytics and alert features. GE Sync sends the same event format to any compatible receiver. You can run the included receiver or implement your own using the [protocol](PROTOCOL.md).
