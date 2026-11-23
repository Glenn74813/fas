package ph.gov.pcso.fas.shared.error;

/**
 * Rewords a refusal for the person reading it, before it leaves the server: a module that owns a kind of code
 * replaces it with words (a setting key with the setting's name, a permission code with what it allows). Messages
 * are written once, in the services, with the precise code; the screens never show the code itself.
 */
public interface MessageWording {

    String reword(String message);
}
