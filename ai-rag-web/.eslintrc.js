module.exports = {
  root: true,
  parserOptions: {
    sourceType: "module",
  },
  parser: "vue-eslint-parser",
  extends: [
    "plugin:vue/strongly-recommended",
    "eslint:recommended",
    "@vue/prettier",
  ],
  env: {
    browser: true,
    node: true,
    es6: true,
  },
  rules: {
    "no-console": "off",
    "no-debugger": "off",
    "no-undef": "off",
    "no-unused-labels": "off",
    "vue/no-multiple-template-root": "off",
    "no-unused-vars": "off",
    "vue/valid-v-slot": "off",
    "semi": [2, "always"],
    "vue/max-attributes-per-line": "off",
    "vue/no-v-model-argument": "off",
    "vue/singleline-html-element-content-newline": "off",
  },
};
