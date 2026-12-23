// Example: Express route that logs a Minecraft player in. npm install express express-session
import express from 'express';
import session from 'express-session';
import { verifyHandover, fileNonceStore } from '../node/vystorm-site.mjs';

const app = express();
app.use(session({ secret: process.env.SESSION_SECRET, resave: false, saveUninitialized: false, cookie: { secure: true, sameSite: 'lax' } }));
const used = fileNonceStore('./vystorm-nonces.json');

app.get('/vystorm', (req, res) => {
  try {
    const player = verifyHandover(String(req.query.vystorm ?? ''), { siteId: 'shop', secret: process.env.VYSTORM_SECRET, nonceStore: used });
    req.session.regenerate(() => {
      req.session.player = { uuid: player.uuid, name: player.name };
      res.redirect('/account');   // drop the token from the address bar
    });
  } catch (e) {
    res.status(400).send('This link has expired or was already used. Type /site shop in game for a new one.');
  }
});

app.get('/account', (req, res) => res.send(req.session.player ? `Hello ${req.session.player.name}` : 'Not signed in'));
app.listen(3000);
