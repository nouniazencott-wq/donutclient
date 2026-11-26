// Shard AI's connection to Claude, through the official Anthropic SDK.

import Anthropic from '@anthropic-ai/sdk';
import { ShardError } from '../core/project.js';

export const DEFAULT_MODEL = 'claude-opus-5-5';
export const DEFAULT_EFFORT = 'high';

// Models whose safety classifiers can decline a request and that support a
// server-side fallback: the API re-runs a declined request on another model
// instead of handing back a refusal. A mod request is occasionally a false
// positive ("make a TNT cannon"), so this is on wherever it exists.
const FALLBACK_MODELS = new Set(['claude-opus-5-5', 'claude-opus-5', 'claude-sonnet-5-5', 'claude-fable-5-2', 'claude-fable-5-1']);

export function hasCredentialsInEnv() {
  return Boolean(process.env.ANTHROPIC_API_KEY || process.env.ANTHROPIC_AUTH_TOKEN);
}

function describe(error) {
  if (error instanceof Anthropic.APIUserAbortError) return new ShardError('cancelled', 'Stopped.');
  if (error instanceof Anthropic.AuthenticationError) {
    return new ShardError('no_key', 'Claude rejected the API key. Check ANTHROPIC_API_KEY (get a key at https://platform.claude.com).');
  }
  if (error instanceof Anthropic.PermissionDeniedError) {
    return new ShardError('no_access', `This API key cannot use that model: ${error.message}`);
  }
  if (error instanceof Anthropic.NotFoundError) {
    return new ShardError('bad_model', `Claude does not know that model. Check SHARD_MODEL. (${error.message})`);
  }
  if (error instanceof Anthropic.RateLimitError) {
    return new ShardError('rate_limited', 'Claude is rate-limiting this API key right now. Wait a minute and try again.');
  }
  if (error instanceof Anthropic.APIConnectionError) {
    return new ShardError('network', 'Could not reach Claude. Check your internet connection and try again.');
  }
  if (error instanceof Anthropic.APIError) {
    return new ShardError('api', `Claude returned an error (${error.status ?? 'unknown'}): ${error.message}`);
  }
  // Anything else happened before a request went out: almost always missing credentials.
  if (!hasCredentialsInEnv()) {
    return new ShardError('setup', 'Shard AI needs an Anthropic API key to think. Set the ANTHROPIC_API_KEY environment variable (create a key at https://platform.claude.com), then start Shard AI again.');
  }
  return new ShardError('setup', `Could not start a request to Claude: ${error?.message ?? error}`);
}

/**
 * Build the `ask` function the engine uses.
 * Each call is one streamed request: fixed instructions (cached) + one user message.
 */
export function createClaudeAsk({ model = process.env.SHARD_MODEL || DEFAULT_MODEL, effort = process.env.SHARD_EFFORT || DEFAULT_EFFORT, onUsage } = {}) {
  let client;

  return async function ask({ system, user, onText, signal }) {
    try {
      client ??= new Anthropic();
      const params = {
        model,
        // Streaming, so a generous cap is safe: a cut-off mod costs a second request.
        max_tokens: 64000,
        thinking: { type: 'adaptive' },
        output_config: { effort },
        // The instructions are identical on every request; caching them makes
        // the fix-up rounds much cheaper.
        system: [{ type: 'text', text: system, cache_control: { type: 'ephemeral' } }],
        messages: [{ role: 'user', content: user }],
      };

      const stream = FALLBACK_MODELS.has(model)
        ? client.beta.messages.stream({ ...params, betas: ['server-side-fallback-2026-07-01'], fallbacks: 'default' }, { signal })
        : client.messages.stream(params, { signal });

      let streamed = '';
      stream.on('text', (delta) => {
        streamed += delta;
        onText?.(streamed);
      });

      const message = await stream.finalMessage();
      onUsage?.(message.usage, message.model);

      if (message.stop_reason === 'refusal') {
        throw new ShardError('refused', 'Claude declined this request. Try describing the mod differently.');
      }

      // If a fallback model took over, only what comes after the last switch
      // is the answer; anything before it is a discarded partial.
      const lastSwitch = message.content.map((block) => block.type).lastIndexOf('fallback');
      const text = message.content
        .slice(lastSwitch + 1)
        .filter((block) => block.type === 'text')
        .map((block) => block.text)
        .join('');
      return { text, truncated: message.stop_reason === 'max_tokens' };
    } catch (error) {
      throw error instanceof ShardError ? error : describe(error);
    }
  };
}
